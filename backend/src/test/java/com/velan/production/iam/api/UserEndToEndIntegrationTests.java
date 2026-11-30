package com.velan.production.iam.api;

import com.github.benmanes.caffeine.cache.Ticker;
import com.velan.production.iam.internal.application.AuthService;
import com.velan.production.iam.internal.application.DepartmentService;
import com.velan.production.iam.internal.application.SectionService;
import com.velan.production.iam.internal.application.UserManagementService;
import com.velan.production.iam.internal.infrastructure.BootstrapAdminProperties;
import com.velan.production.iam.internal.infrastructure.BootstrapAdminRunner;
import com.velan.production.iam.internal.infrastructure.JdbcAuthRepository;
import com.velan.production.iam.internal.infrastructure.JdbcDepartmentRepository;
import com.velan.production.iam.internal.infrastructure.JdbcSectionRepository;
import com.velan.production.iam.internal.infrastructure.JdbcUserAccessRepository;
import com.velan.production.iam.internal.infrastructure.JdbcUserRepository;
import com.velan.production.shared.audit.AuditProperties;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.cache.CacheProperties;
import com.velan.production.shared.config.AppProperties;
import com.velan.production.shared.error.GlobalExceptionHandler;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.PasswordPolicy;
import com.velan.production.shared.security.SecurityConfig;
import com.velan.production.shared.security.SecurityProperties;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.context.annotation.AnnotatedBeanDefinitionReader;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.web.context.support.GenericWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class UserEndToEndIntegrationTests {

    private static final String TEST_SECRET =
            Base64.getEncoder().encodeToString("01234567890123456789012345678901".getBytes(StandardCharsets.UTF_8));
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void fullUserLifecycleWithLoginForcedChangeRoleRevocationDeactivateUnlockResetAndFilters() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_e2e_users", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            DataSourceTransactionManager txManager = new DataSourceTransactionManager(ds);
            AtomicReference<Instant> now = new AtomicReference<>(Instant.now().truncatedTo(ChronoUnit.SECONDS));
            Clock clock = new Clock() {
                @Override public ZoneId getZone() { return ZoneOffset.UTC; }
                @Override public Clock withZone(ZoneId zone) { return this; }
                @Override public Instant instant() { return now.get(); }
            };

            try (GenericWebApplicationContext ctx = new GenericWebApplicationContext(new MockServletContext())) {
                ctx.setEnvironment(new MockEnvironment().withProperty("spring.profiles.active", "test"));
                ctx.registerBean(JdbcTemplate.class, () -> jdbc);
                ctx.registerBean(PlatformTransactionManager.class, () -> txManager);
                ctx.registerBean(SecurityProperties.class, () -> new SecurityProperties(
                        new SecurityProperties.JwtConfig(TEST_SECRET, Duration.ofHours(1), Duration.ofHours(12)),
                        new SecurityProperties.PasswordConfig(4),
                        new SecurityProperties.LockoutConfig(5, Duration.ofMinutes(15)),
                        new SecurityProperties.LoginRateLimitConfig(100)));
                ctx.registerBean(AppProperties.class, () -> new AppProperties(
                        "UTC",
                        new AppProperties.CorsProperties(List.of("http://localhost:5173"), false)));
                ctx.registerBean(AuditProperties.class, () -> new AuditProperties(
                        List.of("password", "passwordHash", "password_hash", "token", "secret")));
                ctx.registerBean(CacheProperties.class, () -> new CacheProperties(Duration.ofMinutes(10), 1000, Map.of()));
                ctx.registerBean(Ticker.class, Ticker::systemTicker);
                ObjectMapper mapper = new ObjectMapper();
                ctx.registerBean(ObjectMapper.class, () -> mapper);
                ctx.registerBean(Clock.class, () -> clock);
                ctx.registerBean(BootstrapAdminProperties.class, () -> new BootstrapAdminProperties(
                        "e2e.admin", "InitAdminPass1", "EMP-E2E-1", "E2E Admin", false));

                new AnnotatedBeanDefinitionReader(ctx).register(
                        WebMvcTxConfig.class,
                        SecurityConfig.class,
                        GlobalExceptionHandler.class,
                        JdbcAuthRepository.class,
                        AuthService.class,
                        AuthController.class,
                        JdbcDepartmentRepository.class,
                        DepartmentService.class,
                        DepartmentController.class,
                        JdbcSectionRepository.class,
                        SectionService.class,
                        SectionController.class,
                        JdbcUserRepository.class,
                        JdbcUserAccessRepository.class,
                        UserManagementService.class,
                        UserController.class);
                ClassPathBeanDefinitionScanner scanner = new ClassPathBeanDefinitionScanner(ctx);
                scanner.addExcludeFilter(new org.springframework.core.type.filter.RegexPatternTypeFilter(
                        java.util.regex.Pattern.compile(".*Tests.*")));
                scanner.scan(
                        "com.velan.production.shared.audit",
                        "com.velan.production.shared.security",
                        "com.velan.production.shared.cache");
                ctx.refresh();

                new BootstrapAdminRunner(
                        ctx.getBean(BootstrapAdminProperties.class),
                        ctx.getBean(PasswordPolicy.class),
                        ctx.getBean(PasswordEncoder.class),
                        ctx.getBean(AuditService.class),
                        providerOf(jdbc),
                        providerOf(txManager)).run(new DefaultApplicationArguments());

                MockMvc mvc = MockMvcBuilders.webAppContextSetup(ctx)
                        .addFilters(ctx.getBean("springSecurityFilterChain", FilterChainProxy.class))
                        .build();

                // 1. Admin login
                String adminToken = login(mvc, "e2e.admin", "InitAdminPass1").get("accessToken").asString();

                // 2. Create department & section
                MvcResult deptRes = mvc.perform(post("/api/v1/departments")
                                .header("Authorization", "Bearer " + adminToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"code\":\"SHOP\",\"name\":\"Machine Shop\"}"))
                        .andExpect(status().isCreated()).andReturn();
                String deptId = MAPPER.readTree(deptRes.getResponse().getContentAsString()).get("id").asString();

                MvcResult secRes = mvc.perform(post("/api/v1/sections")
                                .header("Authorization", "Bearer " + adminToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"code\":\"LATHE\",\"name\":\"Lathe Bay\"}"))
                        .andExpect(status().isCreated()).andReturn();
                String secId = MAPPER.readTree(secRes.getResponse().getContentAsString()).get("id").asString();

                // 3. Create Operator user -> returns one-time temporary password
                MvcResult createRes = mvc.perform(post("/api/v1/users")
                                .header("Authorization", "Bearer " + adminToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"name\":\"Ravi Kumar\",\"employeeId\":\"EMP-201\",\"departmentId\":\"" + deptId
                                        + "\",\"email\":\"ravi@velan.test\",\"login\":\"Ravi.K\",\"role\":\"OPERATOR\",\"sectionIds\":[\"" + secId + "\"]}"))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.user.mustChangePassword").value(true))
                        .andExpect(jsonPath("$.user.passwordHash").doesNotExist())
                        .andReturn();
                JsonNode createdJson = MAPPER.readTree(createRes.getResponse().getContentAsString());
                String userId = createdJson.get("user").get("id").asString();
                String tempPass1 = createdJson.get("temporaryPassword").asString();
                assertNotNull(tempPass1);

                // 4. Operator logs in with temporary password (case-insensitive login), forced to change password
                JsonNode opLogin = login(mvc, "ravi.k", tempPass1);
                assertTrue(opLogin.get("user").get("mustChangePassword").asBoolean());
                String opAccess = opLogin.get("accessToken").asString();

                mvc.perform(post("/api/v1/auth/change-password")
                                .header("Authorization", "Bearer " + opAccess)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"currentPassword\":\"" + tempPass1 + "\",\"newPassword\":\"RaviNewPass9\"}"))
                        .andExpect(status().isOk());

                JsonNode opFresh = login(mvc, "ravi.k", "RaviNewPass9");
                String opRefresh = opFresh.get("refreshToken").asString();

                // 5. Role change to PM revokes refresh tokens immediately and clears user_sections
                mvc.perform(put("/api/v1/users/" + userId + "/role")
                                .header("Authorization", "Bearer " + adminToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"role\":\"PM\",\"reason\":\"Promoted\"}"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.role").value("PM"))
                        .andExpect(jsonPath("$.sections").isEmpty());

                mvc.perform(post("/api/v1/auth/refresh")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"refreshToken\":\"" + opRefresh + "\"}"))
                        .andExpect(status().isUnauthorized());

                // 6. Deactivate blocks login, reactivate allows login
                mvc.perform(patch("/api/v1/users/" + userId + "/status")
                                .header("Authorization", "Bearer " + adminToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"active\":false,\"reason\":\"Leave\"}"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.active").value(false));

                mvc.perform(post("/api/v1/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"login\":\"ravi.k\",\"password\":\"RaviNewPass9\"}"))
                        .andExpect(status().isUnauthorized());

                mvc.perform(patch("/api/v1/users/" + userId + "/status")
                                .header("Authorization", "Bearer " + adminToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"active\":true,\"reason\":\"Returned\"}"))
                        .andExpect(status().isOk());

                // 7. Trigger lockout then Admin unlock
                for (int i = 0; i < 5; i++) {
                    mvc.perform(post("/api/v1/auth/login")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"login\":\"ravi.k\",\"password\":\"WrongPass1\"}"))
                            .andExpect(status().isUnauthorized());
                }
                mvc.perform(post("/api/v1/users/" + userId + "/unlock")
                                .header("Authorization", "Bearer " + adminToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reason\":\"Verified\"}"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.failedLoginCount").value(0));

                // 8. Admin reset-password returns one-time password, updates mustChangePassword, revokes tokens
                MvcResult resetRes = mvc.perform(post("/api/v1/users/" + userId + "/reset-password")
                                .header("Authorization", "Bearer " + adminToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reason\":\"Forgot\"}"))
                        .andExpect(status().isOk()).andReturn();
                String tempPass2 = MAPPER.readTree(resetRes.getResponse().getContentAsString())
                        .get("temporaryPassword").asString();
                assertNotNull(tempPass2);
                assertFalse(tempPass1.equals(tempPass2));

                // 9. List filters (q, departmentId, role, active)
                mvc.perform(get("/api/v1/users")
                                .header("Authorization", "Bearer " + adminToken)
                                .param("q", "ravi")
                                .param("departmentId", deptId)
                                .param("role", "PM")
                                .param("active", "true"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.totalElements").value(1))
                        .andExpect(jsonPath("$.items[0].id").value(userId));

                // 10. Verify no plaintext temp password or hash leaked into audit_logs
                Integer leaked = jdbc.queryForObject("""
                        SELECT COUNT(*) FROM audit_logs
                        WHERE details::text LIKE ? OR details::text LIKE ? OR details::text LIKE '%$2a$%'
                        """, Integer.class, "%" + tempPass1 + "%", "%" + tempPass2 + "%");
                assertEquals(0, leaked);
            }
        });
    }

    private static JsonNode login(MockMvc mvc, String login, String password) throws Exception {
        MvcResult res = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"login\":\"" + login + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return MAPPER.readTree(res.getResponse().getContentAsString());
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(instance);
        when(provider.getIfAvailable(any())).thenReturn(instance);
        return provider;
    }

    @EnableWebMvc
    @EnableWebSecurity
    @EnableTransactionManagement
    static class WebMvcTxConfig {
    }
}
