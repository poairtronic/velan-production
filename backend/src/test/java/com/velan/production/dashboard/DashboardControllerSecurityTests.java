package com.velan.production.dashboard;

import com.velan.production.dashboard.api.DashboardController;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.PermissionService;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = DashboardControllerSecurityTests.TestApp.class)
class DashboardControllerSecurityTests {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private PermissionRepository permissionRepository;

    @Autowired
    @Qualifier("springSecurityFilterChain")
    private Filter springSecurityFilterChain;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private MockMvc mockMvc() {
        return MockMvcBuilders.webAppContextSetup(wac).addFilters(springSecurityFilterChain).build();
    }

    @Test
    void unauthenticatedReturns401() throws Exception {
        mockMvc().perform(get("/api/v1/dashboard/scope"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void deniedPermissionReturns403() throws Exception {
        UUID userId = UUID.randomUUID();
        when(permissionRepository.findUserOverrides(userId)).thenReturn(Map.of("DASHBOARD_VIEW", "DENY"));
        when(permissionRepository.findRolePermissions(userId)).thenReturn(Set.of("DASHBOARD_VIEW"));

        AuthenticatedUser principal = new AuthenticatedUser(userId, "EMP-3", List.of("PM"), false);
        var ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_PM"))));

        mockMvc().perform(get("/api/v1/dashboard/scope")
                        .sessionAttr("SPRING_SECURITY_CONTEXT", ctx))
                .andExpect(status().isForbidden());
    }

    @Test
    void authorizedUserReceivesAllowedSections() throws Exception {
        UUID userId = UUID.randomUUID();
        when(permissionRepository.findUserOverrides(userId)).thenReturn(Map.of());
        when(permissionRepository.findRolePermissions(userId)).thenReturn(Set.of("DASHBOARD_VIEW"));

        AuthenticatedUser principal = new AuthenticatedUser(userId, "EMP-4", List.of("OPERATOR"), false);
        var ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_OPERATOR"))));

        mockMvc().perform(get("/api/v1/dashboard/scope")
                        .sessionAttr("SPRING_SECURITY_CONTEXT", ctx))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.allowedSections[0]").value("OPERATOR_WORK"));
    }

    @Test
    void sectionEndpointsRequireAuthAndPermission() throws Exception {
        mockMvc().perform(get("/api/v1/dashboard/vendor")).andExpect(status().isUnauthorized());
        mockMvc().perform(get("/api/v1/dashboard/quality")).andExpect(status().isUnauthorized());
        mockMvc().perform(get("/api/v1/dashboard/sc-progress")).andExpect(status().isUnauthorized());

        UUID userId = UUID.randomUUID();
        when(permissionRepository.findUserOverrides(userId)).thenReturn(Map.of("DASHBOARD_VIEW", "DENY"));
        when(permissionRepository.findRolePermissions(userId)).thenReturn(Set.of("DASHBOARD_VIEW"));

        AuthenticatedUser principal = new AuthenticatedUser(userId, "EMP-5", List.of("PM"), false);
        var ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_PM"))));

        mockMvc().perform(get("/api/v1/dashboard/vendor").sessionAttr("SPRING_SECURITY_CONTEXT", ctx))
                .andExpect(status().isForbidden());
        mockMvc().perform(get("/api/v1/dashboard/quality").sessionAttr("SPRING_SECURITY_CONTEXT", ctx))
                .andExpect(status().isForbidden());
        mockMvc().perform(get("/api/v1/dashboard/sc-progress").sessionAttr("SPRING_SECURITY_CONTEXT", ctx))
                .andExpect(status().isForbidden());
        mockMvc().perform(get("/api/v1/dashboard/drilldown/pieces").param("scId", UUID.randomUUID().toString())
                        .sessionAttr("SPRING_SECURITY_CONTEXT", ctx))
                .andExpect(status().isForbidden());
    }

    @Test
    void allSixRolesCanCallDrilldownPiecesWhenPermitted() throws Exception {
        for (String role : List.of("ADMIN", "PM", "MANAGEMENT", "QC", "OPERATOR", "DESIGNER")) {
            UUID userId = UUID.randomUUID();
            when(permissionRepository.findUserOverrides(userId)).thenReturn(Map.of());
            when(permissionRepository.findRolePermissions(userId)).thenReturn(Set.of("DASHBOARD_VIEW"));

            AuthenticatedUser principal = new AuthenticatedUser(userId, "EMP-" + role, List.of(role), false);
            var ctx = SecurityContextHolder.createEmptyContext();
            ctx.setAuthentication(new UsernamePasswordAuthenticationToken(
                    principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));

            mockMvc().perform(get("/api/v1/dashboard/drilldown/pieces")
                            .param("scId", UUID.randomUUID().toString())
                            .sessionAttr("SPRING_SECURITY_CONTEXT", ctx))
                    .andExpect(status().isOk());
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration(excludeName = {
            "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration",
            "org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration"
    })
    @EnableMethodSecurity
    @Import({DashboardController.class, DashboardScopeResolver.class})
    static class TestApp {

        @Bean
        PermissionRepository permissionRepository() {
            return mock(PermissionRepository.class);
        }

        @Bean
        ShopFloorService shopFloorService() {
            return mock(ShopFloorService.class);
        }

        @Bean
        VendorDashboardService vendorDashboardService() {
            return mock(VendorDashboardService.class);
        }

        @Bean
        QualityDashboardService qualityDashboardService() {
            return mock(QualityDashboardService.class);
        }

        @Bean
        ScProgressDashboardService scProgressDashboardService() {
            return mock(ScProgressDashboardService.class);
        }

        @Bean
        DashboardSummaryService dashboardSummaryService() {
            return mock(DashboardSummaryService.class);
        }

        @Bean("permissions")
        PermissionService permissionService(PermissionRepository repo) {
            return new PermissionService(repo);
        }

        @Bean
        SecurityFilterChain testFilterChain(HttpSecurity http) throws Exception {
            return http
                    .csrf(csrf -> csrf.disable())
                    .authorizeHttpRequests(auth -> auth.anyRequest().authenticated())
                    .httpBasic(basic -> {})
                    .build();
        }
    }
}
