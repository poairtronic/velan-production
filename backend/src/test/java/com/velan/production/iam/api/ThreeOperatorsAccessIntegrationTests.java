package com.velan.production.iam.api;

import com.github.benmanes.caffeine.cache.Ticker;
import com.velan.production.iam.internal.application.AuthService;
import com.velan.production.iam.internal.application.DepartmentService;
import com.velan.production.iam.internal.application.RoleCatalogService;
import com.velan.production.iam.internal.application.UserAccessService;
import com.velan.production.iam.internal.application.UserManagementService;
import com.velan.production.iam.internal.infrastructure.BootstrapAdminProperties;
import com.velan.production.iam.internal.infrastructure.BootstrapAdminRunner;
import com.velan.production.iam.internal.infrastructure.JdbcAuthRepository;
import com.velan.production.iam.internal.infrastructure.JdbcDepartmentRepository;
import com.velan.production.iam.internal.infrastructure.JdbcRoleRepository;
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
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.GenericWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ThreeOperatorsAccessIntegrationTests {

    private static final String TEST_SECRET =
            Base64.getEncoder().encodeToString("01234567890123456789012345678901".getBytes(StandardCharsets.UTF_8));
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void perUserModuleAccessIsolatesThreeOperatorsAndClearsOnRoleChange() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_three_ops", (conn, schema) -> {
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
                        "e2e.admin", "InitAdminPass1", "EMP-ADM", "E2E Admin", false));

                new AnnotatedBeanDefinitionReader(ctx).register(
                        WebMvcTxConfig.class,
                        SecurityConfig.class,
                        GlobalExceptionHandler.class,
                        JdbcAuthRepository.class,
                        AuthService.class,
                        AuthController.class,
                        JdbcDepartmentRepository.class,
                        DepartmentService.class,
                        JdbcSectionRepository.class,
                        JdbcUserRepository.class,
                        JdbcRoleRepository.class,
                        JdbcUserAccessRepository.class,
                        UserManagementService.class,
                        UserController.class,
                        RoleCatalogService.class,
                        RoleController.class,
                        UserAccessService.class,
                        UserAccessController.class,
                        ModuleGuardProbeController.class);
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

                String adminToken = login(mvc, "e2e.admin", "InitAdminPass1");
                String systemDeptId = jdbc.queryForObject("SELECT id FROM departments WHERE code = 'SYSTEM'", String.class);

                OperatorAccount opA = createOperator(mvc, adminToken, systemDeptId, "op.a", "EMP-OA");
                OperatorAccount opB = createOperator(mvc, adminToken, systemDeptId, "op.b", "EMP-OB");
                OperatorAccount opC = createOperator(mvc, adminToken, systemDeptId, "op.c", "EMP-OC");

                // Baseline: all 3 Operators have EXECUTION (OPERATOR_MEASUREMENTS_WRITE) and lack QUALITY (QC_MEASUREMENTS_WRITE)
                mvc.perform(get("/api/v1/test-probe/execution").header("Authorization", "Bearer " + opA.token))
                        .andExpect(status().isOk());
                mvc.perform(get("/api/v1/test-probe/quality").header("Authorization", "Bearer " + opB.token))
                        .andExpect(status().isForbidden());

                // 1. Deny EXECUTION for Operator A only -> A gets 403 immediately; B and C still pass 200
                mvc.perform(put("/api/v1/users/" + opA.id + "/access/modules/EXECUTION")
                                .header("Authorization", "Bearer " + adminToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"state\":\"DENY\",\"reason\":\"Temp restriction\"}"))
                        .andExpect(status().isOk());

                mvc.perform(get("/api/v1/test-probe/execution").header("Authorization", "Bearer " + opA.token))
                        .andExpect(status().isForbidden());
                mvc.perform(get("/api/v1/test-probe/execution").header("Authorization", "Bearer " + opB.token))
                        .andExpect(status().isOk());
                mvc.perform(get("/api/v1/test-probe/execution").header("Authorization", "Bearer " + opC.token))
                        .andExpect(status().isOk());

                // 2. Allow QUALITY for Operator B (role never had it) -> B passes 200 immediately; A and C stay 403
                mvc.perform(put("/api/v1/users/" + opB.id + "/access/modules/QUALITY")
                                .header("Authorization", "Bearer " + adminToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"state\":\"ALLOW\",\"reason\":\"Backup QC\"}"))
                        .andExpect(status().isOk());

                mvc.perform(get("/api/v1/test-probe/quality").header("Authorization", "Bearer " + opB.token))
                        .andExpect(status().isOk());
                mvc.perform(get("/api/v1/test-probe/quality").header("Authorization", "Bearer " + opA.token))
                        .andExpect(status().isForbidden());
                mvc.perform(get("/api/v1/test-probe/quality").header("Authorization", "Bearer " + opC.token))
                        .andExpect(status().isForbidden());

                // 3. Per-permission DENY inside QUALITY for B -> QUALITY state becomes MIXED
                mvc.perform(put("/api/v1/users/" + opB.id + "/access/permissions/QC_FLAG_RAISE")
                                .header("Authorization", "Bearer " + adminToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"effect\":\"DENY\",\"reason\":\"No flagging\"}"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.modules[?(@.module=='QUALITY')].state").value("MIXED"));

                // 4. ROLE_DEFAULT restores Operator A's EXECUTION access
                mvc.perform(put("/api/v1/users/" + opA.id + "/access/modules/EXECUTION")
                                .header("Authorization", "Bearer " + adminToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"state\":\"ROLE_DEFAULT\",\"reason\":\"Restored\"}"))
                        .andExpect(status().isOk());
                mvc.perform(get("/api/v1/test-probe/execution").header("Authorization", "Bearer " + opA.token))
                        .andExpect(status().isOk());

                // 5. Role change on Operator B clears all overrides and audits them
                mvc.perform(put("/api/v1/users/" + opB.id + "/role")
                                .header("Authorization", "Bearer " + adminToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"role\":\"PM\",\"reason\":\"Promoted\"}"))
                        .andExpect(status().isOk());

                Integer remainingOverrides = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM user_permission_overrides WHERE user_id = ?::uuid",
                        Integer.class, opB.id);
                assertEquals(0, remainingOverrides);
            }
        });
    }

    private static OperatorAccount createOperator(
            MockMvc mvc, String adminToken, String deptId, String login, String empId) throws Exception {
        MvcResult created = mvc.perform(post("/api/v1/users")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + login + "\",\"employeeId\":\"" + empId + "\",\"departmentId\":\""
                                + deptId + "\",\"login\":\"" + login + "\",\"role\":\"OPERATOR\"}"))
                .andExpect(status().isCreated()).andReturn();
        JsonNode json = MAPPER.readTree(created.getResponse().getContentAsString());
        String id = json.get("user").get("id").asString();
        String tempPass = json.get("temporaryPassword").asString();

        String initialToken = login(mvc, login, tempPass);
        MvcResult changed = mvc.perform(post("/api/v1/auth/change-password")
                        .header("Authorization", "Bearer " + initialToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"" + tempPass + "\",\"newPassword\":\"OperatorPass9\"}"))
                .andExpect(status().isOk()).andReturn();
        String accessToken = MAPPER.readTree(changed.getResponse().getContentAsString()).get("accessToken").asString();
        return new OperatorAccount(id, accessToken);
    }

    private static String login(MockMvc mvc, String login, String password) throws Exception {
        MvcResult res = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"login\":\"" + login + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk()).andReturn();
        return MAPPER.readTree(res.getResponse().getContentAsString()).get("accessToken").asString();
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(instance);
        when(provider.getIfAvailable(any())).thenReturn(instance);
        return provider;
    }

    private record OperatorAccount(String id, String token) {
    }

    @RestController
    static class ModuleGuardProbeController {

        @GetMapping("/api/v1/test-probe/execution")
        @PreAuthorize("@permissions.has('OPERATOR_MEASUREMENTS_WRITE')")
        public String execution() {
            return "ok";
        }

        @GetMapping("/api/v1/test-probe/quality")
        @PreAuthorize("@permissions.has('QC_MEASUREMENTS_WRITE')")
        public String quality() {
            return "ok";
        }
    }

    @EnableWebMvc
    @EnableWebSecurity
    @EnableTransactionManagement
    static class WebMvcTxConfig {
    }
}
