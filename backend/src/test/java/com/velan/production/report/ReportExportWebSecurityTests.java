package com.velan.production.report;

import com.velan.production.dashboard.DashboardSummaryResponse;
import com.velan.production.dashboard.DashboardSummaryService;
import com.velan.production.report.api.ReportExportController;
import com.velan.production.report.domain.DailyReportRunStatus;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.PermissionService;
import com.velan.production.shared.storage.FileStoragePort;
import jakarta.servlet.Filter;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = ReportExportWebSecurityTests.TestApp.class)
class ReportExportWebSecurityTests {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private PermissionRepository permissionRepository;

    @Autowired
    private DashboardSummaryService dashboardSummaryService;

    @Autowired
    private DailyReportRunRepository runRepository;

    @Autowired
    private FileStoragePort fileStorage;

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

    private static org.springframework.security.core.context.SecurityContext authContext(UUID userId, String role) {
        AuthenticatedUser principal = new AuthenticatedUser(userId, "EMP-" + role, List.of(role), false);
        var ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
        return ctx;
    }

    @Test
    void reportsEndpointsAllowPermittedRoleGrantedPrincipalAndDenyWithoutPermission() throws Exception {
        UUID adminId = UUID.randomUUID();
        when(permissionRepository.findUserOverrides(adminId)).thenReturn(Map.of());
        when(permissionRepository.findRolePermissions(adminId)).thenReturn(Set.of("REPORTS_VIEW"));
        when(dashboardSummaryService.getSummary(any(), any(), anyInt(), anyInt(), anyBoolean()))
                .thenReturn(new DashboardSummaryResponse(null, null, null, null));

        LocalDate date = LocalDate.of(2026, 12, 15);
        DailyReportRun run = new DailyReportRun(
                UUID.randomUUID(), date, DailyReportRunStatus.GENERATED, 1, null, "reports/daily/test.xlsx",
                Instant.now(), null, Instant.now(), Instant.now());
        when(runRepository.findRecentGenerated(30, 0)).thenReturn(List.of(run));
        when(runRepository.findByReportDate(date)).thenReturn(Optional.of(run));
        when(fileStorage.get("reports/daily/test.xlsx")).thenReturn(new ByteArrayInputStream(new byte[] {1, 2}));

        mockMvc().perform(get("/api/v1/reports/export").sessionAttr("SPRING_SECURITY_CONTEXT", authContext(adminId, "ADMIN")))
                .andExpect(status().isOk());
        mockMvc().perform(get("/api/v1/reports/daily").sessionAttr("SPRING_SECURITY_CONTEXT", authContext(adminId, "ADMIN")))
                .andExpect(status().isOk());
        mockMvc().perform(get("/api/v1/reports/daily/2026-12-15/download")
                        .sessionAttr("SPRING_SECURITY_CONTEXT", authContext(adminId, "ADMIN")))
                .andExpect(status().isOk());

        UUID deniedId = UUID.randomUUID();
        when(permissionRepository.findUserOverrides(deniedId)).thenReturn(Map.of("REPORTS_VIEW", "DENY"));
        when(permissionRepository.findRolePermissions(deniedId)).thenReturn(Set.of("REPORTS_VIEW"));

        mockMvc().perform(get("/api/v1/reports/export").sessionAttr("SPRING_SECURITY_CONTEXT", authContext(deniedId, "ADMIN")))
                .andExpect(status().isForbidden());
        mockMvc().perform(get("/api/v1/reports/daily").sessionAttr("SPRING_SECURITY_CONTEXT", authContext(deniedId, "ADMIN")))
                .andExpect(status().isForbidden());
        mockMvc().perform(get("/api/v1/reports/daily/2026-12-15/download")
                        .sessionAttr("SPRING_SECURITY_CONTEXT", authContext(deniedId, "ADMIN")))
                .andExpect(status().isForbidden());
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration(exclude = {
            org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration.class,
            org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration.class
    })
    @EnableMethodSecurity
    @Import(ReportExportController.class)
    static class TestApp {

        @Bean
        PermissionRepository permissionRepository() {
            return mock(PermissionRepository.class);
        }

        @Bean("permissions")
        PermissionService permissionService(PermissionRepository repo) {
            return new PermissionService(repo);
        }

        @Bean
        DashboardSummaryService dashboardSummaryService() {
            return mock(DashboardSummaryService.class);
        }

        @Bean
        DailyReportWorkbookBuilder workbookBuilder() {
            return new DailyReportWorkbookBuilder();
        }

        @Bean
        DailyReportRunRepository runRepository() {
            return mock(DailyReportRunRepository.class);
        }

        @Bean
        FileStoragePort fileStorage() {
            return mock(FileStoragePort.class);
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
