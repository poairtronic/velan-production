package com.velan.production.notification;

import com.velan.production.notification.internal.api.NotificationPolicyController;
import com.velan.production.notification.internal.application.NotificationPolicyService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.PermissionService;
import jakarta.servlet.Filter;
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

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = NotificationPolicyControllerSecurityTests.TestApp.class)
class NotificationPolicyControllerSecurityTests {

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private PermissionRepository permissionRepository;

    @Autowired
    private NotificationPolicyService policyService;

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
    void notificationPolicyAllowsPermittedAdminAndDeniesWithoutPermission() throws Exception {
        UUID adminId = UUID.randomUUID();
        when(permissionRepository.findUserOverrides(adminId)).thenReturn(Map.of());
        when(permissionRepository.findRolePermissions(adminId)).thenReturn(Set.of("NOTIFICATION_SETTINGS_MANAGE"));
        when(policyService.listRules()).thenReturn(List.of());

        mockMvc().perform(get("/api/v1/admin/notification-policy")
                        .sessionAttr("SPRING_SECURITY_CONTEXT", authContext(adminId, "ADMIN")))
                .andExpect(status().isOk());

        UUID pmId = UUID.randomUUID();
        when(permissionRepository.findUserOverrides(pmId)).thenReturn(Map.of());
        when(permissionRepository.findRolePermissions(pmId)).thenReturn(Set.of());

        mockMvc().perform(get("/api/v1/admin/notification-policy")
                        .sessionAttr("SPRING_SECURITY_CONTEXT", authContext(pmId, "PM")))
                .andExpect(status().isForbidden());
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration(exclude = {
            org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration.class,
            org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration.class
    })
    @EnableMethodSecurity
    @Import(NotificationPolicyController.class)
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
        NotificationPolicyService policyService() {
            return mock(NotificationPolicyService.class);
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
