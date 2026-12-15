package com.velan.production.iam.api;

import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditQueryService;
import com.velan.production.shared.error.GlobalExceptionHandler;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.PermissionService;
import jakarta.servlet.Filter;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = AuditLogControllerTests.TestApp.class)
class AuditLogControllerTests {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private PermissionRepository permissionRepository;

    @Autowired
    private AuditQueryService auditQueryService;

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
    void unauthenticatedReturns401AndNonAdminReturns403() throws Exception {
        mockMvc().perform(get("/api/v1/admin/audit-logs"))
                .andExpect(status().isUnauthorized());

        UUID pmId = UUID.randomUUID();
        when(permissionRepository.findUserOverrides(pmId)).thenReturn(Map.of());
        when(permissionRepository.findRolePermissions(pmId)).thenReturn(Set.of("VIEW_APP_DATA"));

        mockMvc().perform(get("/api/v1/admin/audit-logs")
                        .sessionAttr("SPRING_SECURITY_CONTEXT", authContext(pmId, "PM")))
                .andExpect(status().isForbidden());
    }

    @Test
    void permittedAdminQueriesWithFiltersAndPaging() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();
        Instant from = Instant.parse("2026-12-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-15T23:59:59Z");

        when(permissionRepository.findUserOverrides(adminId)).thenReturn(Map.of());
        when(permissionRepository.findRolePermissions(adminId)).thenReturn(Set.of("AUDIT_LOGS_VIEW"));

        AuditQueryService.AuditRecord row = new AuditQueryService.AuditRecord(
                recordId, scId, "req-123", actorId, "ADMIN", "CREATE", "users", actorId.toString(),
                "{\"login\":\"e2e.pm\"}", Instant.parse("2026-12-15T10:00:00Z"));
        when(auditQueryService.search(
                eq("users"),
                eq(actorId.toString()),
                eq(scId),
                eq(actorId),
                eq(AuditAction.CREATE),
                eq(from),
                eq(to),
                eq(new PageQuery(1, 25, "created_at,asc"))))
                .thenReturn(new PageQuery.PageResult<>(List.of(row), 1, 25, 26L, 2));

        mockMvc().perform(get("/api/v1/admin/audit-logs")
                        .param("entityType", "users")
                        .param("entityId", actorId.toString())
                        .param("scId", scId.toString())
                        .param("actorId", actorId.toString())
                        .param("action", "CREATE")
                        .param("from", from.toString())
                        .param("to", to.toString())
                        .param("page", "1")
                        .param("size", "25")
                        .param("sort", "created_at,asc")
                        .sessionAttr("SPRING_SECURITY_CONTEXT", authContext(adminId, "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(25))
                .andExpect(jsonPath("$.totalElements").value(26))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.items[0].id").value(recordId.toString()))
                .andExpect(jsonPath("$.items[0].action").value("CREATE"));

        verify(auditQueryService).search(
                "users", actorId.toString(), scId, actorId, AuditAction.CREATE, from, to,
                new PageQuery(1, 25, "created_at,asc"));
    }

    @Test
    void invalidPagingOrDateRangeReturns400() throws Exception {
        UUID adminId = UUID.randomUUID();
        when(permissionRepository.findUserOverrides(adminId)).thenReturn(Map.of());
        when(permissionRepository.findRolePermissions(adminId)).thenReturn(Set.of("AUDIT_LOGS_VIEW"));

        mockMvc().perform(get("/api/v1/admin/audit-logs")
                        .param("page", "-1")
                        .sessionAttr("SPRING_SECURITY_CONTEXT", authContext(adminId, "ADMIN")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ERR_VALIDATION"));

        mockMvc().perform(get("/api/v1/admin/audit-logs")
                        .param("from", "2026-12-16T00:00:00Z")
                        .param("to", "2026-12-15T00:00:00Z")
                        .sessionAttr("SPRING_SECURITY_CONTEXT", authContext(adminId, "ADMIN")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ERR_VALIDATION"));
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration(exclude = {
            org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration.class,
            org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration.class
    })
    @EnableMethodSecurity
    @Import({AuditLogController.class, GlobalExceptionHandler.class})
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
        AuditQueryService auditQueryService() {
            return mock(AuditQueryService.class);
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
