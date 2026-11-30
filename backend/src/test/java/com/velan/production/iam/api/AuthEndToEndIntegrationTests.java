package com.velan.production.iam.api;

import com.github.benmanes.caffeine.cache.Ticker;
import com.velan.production.iam.internal.application.AuthService;
import com.velan.production.iam.internal.infrastructure.BootstrapAdminProperties;
import com.velan.production.iam.internal.infrastructure.BootstrapAdminRunner;
import com.velan.production.iam.internal.infrastructure.JdbcAuthRepository;
import com.velan.production.shared.audit.AuditProperties;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.AnnotatedBeanDefinitionReader;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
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

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(OutputCaptureExtension.class)
class AuthEndToEndIntegrationTests {

    private static final String TEST_SECRET =
            Base64.getEncoder().encodeToString("01234567890123456789012345678901".getBytes(StandardCharsets.UTF_8));
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void fullAuthLifecycleFromBootstrapToReuseAndLogoutWithExactAuditSequence(CapturedOutput output) throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_e2e_auth", (conn, schema) -> {
            javax.sql.DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            DataSourceTransactionManager txManager = new DataSourceTransactionManager(ds);
            AtomicReference<Instant> now = new AtomicReference<>(Instant.now().truncatedTo(ChronoUnit.SECONDS));
            Clock clock = new Clock() {
                @Override public ZoneId getZone() { return ZoneOffset.UTC; }
                @Override public Clock withZone(ZoneId zone) { return this; }
                @Override public Instant instant() { return now.get(); }
            };

            String initialPass = "InitAdminPass1";
            String newPass = "NewAdminPass2";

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
                ctx.registerBean(ObjectMapper.class, () -> new ObjectMapper());
                ctx.registerBean(Clock.class, () -> clock);
                ctx.registerBean(BootstrapAdminProperties.class, () -> new BootstrapAdminProperties(
                        "e2e.admin", initialPass, "EMP-E2E-1", "E2E Admin", true));
                new AnnotatedBeanDefinitionReader(ctx).register(
                        WebMvcTxConfig.class,
                        SecurityConfig.class,
                        GlobalExceptionHandler.class,
                        JdbcAuthRepository.class,
                        AuthService.class,
                        AuthController.class,
                        E2eProtectedController.class);
                ClassPathBeanDefinitionScanner scanner = new ClassPathBeanDefinitionScanner(ctx);
                scanner.addExcludeFilter(new org.springframework.core.type.filter.RegexPatternTypeFilter(
                        java.util.regex.Pattern.compile(".*Tests.*")));
                scanner.scan(
                        "com.velan.production.shared.audit",
                        "com.velan.production.shared.security",
                        "com.velan.production.shared.cache");
                ctx.refresh();

                BootstrapAdminRunner runner = new BootstrapAdminRunner(
                        ctx.getBean(BootstrapAdminProperties.class),
                        ctx.getBean(PasswordPolicy.class),
                        ctx.getBean(org.springframework.security.crypto.password.PasswordEncoder.class),
                        ctx.getBean(com.velan.production.shared.audit.AuditService.class),
                        providerOf(jdbc),
                        providerOf(txManager));
                runner.run(new DefaultApplicationArguments());

                MockMvc mvc = MockMvcBuilders.webAppContextSetup(ctx)
                        .addFilters(ctx.getBean("springSecurityFilterChain", FilterChainProxy.class))
                        .build();

                // 1. Login succeeds with mustChangePassword = true
                MvcResult loginRes = mvc.perform(post("/api/v1/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"login\":\"e2e.admin\",\"password\":\"" + initialPass + "\"}"))
                        .andExpect(status().isOk())
                        .andExpect(header().string("Cache-Control", containsString("no-store")))
                        .andExpect(header().string("Pragma", "no-cache"))
                        .andExpect(jsonPath("$.user.mustChangePassword").value(true))
                        .andReturn();
                String loginBody = loginRes.getResponse().getContentAsString();
                assertFalse(loginBody.contains(initialPass));
                assertFalse(loginBody.contains("passwordHash"));
                JsonNode loginJson = MAPPER.readTree(loginBody);
                String access1 = loginJson.get("accessToken").asString();
                String refresh1 = loginJson.get("refreshToken").asString();

                // 2. Protected endpoint returns 403 ERR_PASSWORD_CHANGE_REQUIRED
                mvc.perform(get("/api/v1/e2e/protected")
                                .header("Authorization", "Bearer " + access1))
                        .andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("ERR_PASSWORD_CHANGE_REQUIRED"));

                // 3. /me works under gate
                mvc.perform(get("/api/v1/auth/me")
                                .header("Authorization", "Bearer " + access1))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.user.mustChangePassword").value(true));

                // 4. change-password returns new tokens and clears flag
                now.set(now.get().plusSeconds(5));
                MvcResult chgRes = mvc.perform(post("/api/v1/auth/change-password")
                                .header("Authorization", "Bearer " + access1)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"currentPassword\":\"" + initialPass + "\",\"newPassword\":\"" + newPass + "\"}"))
                        .andExpect(status().isOk())
                        .andExpect(header().string("Cache-Control", containsString("no-store")))
                        .andExpect(jsonPath("$.user.mustChangePassword").value(false))
                        .andReturn();
                String chgBody = chgRes.getResponse().getContentAsString();
                assertFalse(chgBody.contains(initialPass));
                assertFalse(chgBody.contains(newPass));
                JsonNode chgJson = MAPPER.readTree(chgBody);
                String access2 = chgJson.get("accessToken").asString();
                String refresh2 = chgJson.get("refreshToken").asString();

                // 5. Old access token is rejected
                mvc.perform(get("/api/v1/e2e/protected")
                                .header("Authorization", "Bearer " + access1))
                        .andExpect(status().isUnauthorized())
                        .andExpect(jsonPath("$.code").value("ERR_UNAUTHORIZED"));

                // 6. Protected endpoint works with new access token
                mvc.perform(get("/api/v1/e2e/protected")
                                .header("Authorization", "Bearer " + access2))
                        .andExpect(status().isOk());

                // 7. Refresh rotates
                now.set(now.get().plusSeconds(5));
                MvcResult refRes = mvc.perform(post("/api/v1/auth/refresh")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"refreshToken\":\"" + refresh2 + "\"}"))
                        .andExpect(status().isOk())
                        .andReturn();
                String refresh3 = MAPPER.readTree(refRes.getResponse().getContentAsString()).get("refreshToken").asString();

                // 8. Reusing old refresh2 revokes the family and newest refresh3 also fails
                mvc.perform(post("/api/v1/auth/refresh")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"refreshToken\":\"" + refresh2 + "\"}"))
                        .andExpect(status().isUnauthorized())
                        .andExpect(jsonPath("$.code").value("ERR_UNAUTHORIZED"));
                mvc.perform(post("/api/v1/auth/refresh")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"refreshToken\":\"" + refresh3 + "\"}"))
                        .andExpect(status().isUnauthorized())
                        .andExpect(jsonPath("$.code").value("ERR_UNAUTHORIZED"));

                // 9. Logout is idempotent (204)
                mvc.perform(post("/api/v1/auth/logout")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"refreshToken\":\"" + refresh3 + "\"}"))
                        .andExpect(status().isNoContent());
                mvc.perform(post("/api/v1/auth/logout")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"refreshToken\":\"" + refresh3 + "\"}"))
                        .andExpect(status().isNoContent());

                // 10. Exact audit action sequence
                List<String> actions = jdbc.queryForList(
                        "SELECT action FROM audit_logs ORDER BY created_at ASC", String.class);
                assertEquals(
                        List.of("CREATE", "LOGIN_SUCCESS", "PASSWORD_CHANGE", "TOKEN_REFRESH",
                                "TOKEN_REUSE_DETECTED", "TOKEN_REUSE_DETECTED"),
                        actions);

                // 11. No password, hash, or token in audit_logs or log output
                List<String> auditPayloads = jdbc.queryForList("SELECT details::text FROM audit_logs", String.class);
                String storedHash = jdbc.queryForObject(
                        "SELECT password_hash FROM users WHERE login = 'e2e.admin'", String.class);
                for (String payload : auditPayloads) {
                    if (payload != null) {
                        assertFalse(payload.contains(initialPass));
                        assertFalse(payload.contains(newPass));
                        assertFalse(payload.contains(storedHash));
                        assertFalse(payload.contains(access1));
                        assertFalse(payload.contains(access2));
                        assertFalse(payload.contains(refresh1));
                        assertFalse(payload.contains(refresh2));
                        assertFalse(payload.contains(refresh3));
                    }
                }
                String logs = output.getOut();
                assertFalse(logs.contains(initialPass));
                assertFalse(logs.contains(newPass));
                assertFalse(logs.contains(storedHash));
                assertFalse(logs.contains(access1));
                assertFalse(logs.contains(access2));
                assertFalse(logs.contains(refresh1));
                assertFalse(logs.contains(refresh2));
                assertFalse(logs.contains(refresh3));
                assertTrue(true);
            }
        });
    }

    @EnableWebMvc
    @EnableWebSecurity
    @EnableTransactionManagement
    static class WebMvcTxConfig {
    }

    @RestController
    static class E2eProtectedController {
        @GetMapping("/api/v1/e2e/protected")
        @PreAuthorize("@permissions.has('VIEW_APP_DATA')")
        public String ok() {
            return "ok";
        }
    }

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
            @Override public T getObject() { return instance; }
        };
    }
}
