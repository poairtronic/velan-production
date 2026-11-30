package com.velan.production.iam.api;

import com.github.benmanes.caffeine.cache.Ticker;
import com.velan.production.iam.api.domain.ModuleTargetState;
import com.velan.production.iam.internal.application.DepartmentService;
import com.velan.production.iam.internal.application.RoleCatalogService;
import com.velan.production.iam.internal.application.SectionService;
import com.velan.production.iam.internal.application.UserAccessService;
import com.velan.production.iam.internal.application.UserManagementService;
import com.velan.production.iam.internal.domain.DepartmentRepository;
import com.velan.production.iam.internal.domain.PermissionEffect;
import com.velan.production.iam.internal.domain.SectionRepository;
import com.velan.production.iam.internal.domain.UserRepository;
import com.velan.production.iam.internal.infrastructure.BootstrapAdminProperties;
import com.velan.production.iam.internal.infrastructure.JdbcAuthRepository;
import com.velan.production.iam.internal.infrastructure.JdbcDepartmentRepository;
import com.velan.production.iam.internal.infrastructure.JdbcRoleRepository;
import com.velan.production.iam.internal.infrastructure.JdbcSectionRepository;
import com.velan.production.iam.internal.infrastructure.JdbcUserAccessRepository;
import com.velan.production.iam.internal.infrastructure.JdbcUserRepository;
import com.velan.production.shared.audit.AuditProperties;
import com.velan.production.shared.cache.CacheConfig;
import com.velan.production.shared.cache.CacheNames;
import com.velan.production.shared.cache.CacheProperties;
import com.velan.production.shared.config.AppProperties;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.JwtService;
import com.velan.production.shared.security.PermissionService;
import com.velan.production.shared.security.SecurityConfig;
import com.velan.production.shared.security.SecurityProperties;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.AnnotatedBeanDefinitionReader;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.web.context.support.GenericWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Phase10HardeningTests {

    private static final String TEST_SECRET =
            Base64.getEncoder().encodeToString("01234567890123456789012345678901".getBytes(StandardCharsets.UTF_8));
    private static final Instant NOW = Instant.parse("2026-11-30T08:00:00Z");

    @Test
    void everyPhase10ControllerMethodHasExpectedPreAuthorizeAnnotation() {
        assertControllerPermissions(DepartmentController.class, "USER_LIFECYCLE_MANAGE");
        assertControllerPermissions(SectionController.class, "USER_LIFECYCLE_MANAGE");
        assertControllerPermissions(UserController.class, "USER_LIFECYCLE_MANAGE");
        assertControllerPermissions(RoleController.class, "ROLE_PERMISSION_MANAGE");
        assertControllerPermissions(UserAccessController.class, "ROLE_PERMISSION_MANAGE");
    }

    @Test
    void cacheHitEvictionAfterCommitAuditCoverageAndConstantQueryCountsHoldOnPostgres() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p10_hardening", (conn, schema) -> {
            DataSource rawDs = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            AtomicInteger queryCount = new AtomicInteger(0);
            DataSource countingDs = countingDataSource(rawDs, queryCount);
            JdbcTemplate countingJdbc = new JdbcTemplate(countingDs);

            try (GenericWebApplicationContext ctx = new GenericWebApplicationContext(new MockServletContext())) {
                ctx.setEnvironment(new MockEnvironment().withProperty("spring.profiles.active", "test"));
                ctx.registerBean(JdbcTemplate.class, () -> countingJdbc);
                ctx.registerBean(PlatformTransactionManager.class, () -> new DataSourceTransactionManager(countingDs));
                ctx.registerBean(SecurityProperties.class, () -> new SecurityProperties(
                        new SecurityProperties.JwtConfig(TEST_SECRET, Duration.ofHours(1), Duration.ofHours(12)),
                        new SecurityProperties.PasswordConfig(4),
                        new SecurityProperties.LockoutConfig(5, Duration.ofMinutes(15)),
                        new SecurityProperties.LoginRateLimitConfig(100)));
                ctx.registerBean(AppProperties.class, () -> new AppProperties(
                        "UTC",
                        new AppProperties.CorsProperties(List.of("http://localhost:5173"), false)));
                ctx.registerBean(BootstrapAdminProperties.class, () -> new BootstrapAdminProperties(
                        null, null, null, null, false));
                ctx.registerBean(AuditProperties.class, () -> new AuditProperties(
                        List.of("password", "passwordHash", "password_hash", "token", "secret")));
                ctx.registerBean(CacheProperties.class, () -> new CacheProperties(Duration.ofMinutes(10), 1000, Map.of()));
                ctx.registerBean(Ticker.class, Ticker::systemTicker);
                ObjectMapper mapper = new ObjectMapper();
                ctx.registerBean(ObjectMapper.class, () -> mapper);
                ctx.registerBean(Clock.class, () -> Clock.fixed(NOW, ZoneOffset.UTC));
                ctx.registerBean(PasswordEncoder.class, () -> new BCryptPasswordEncoder(4));
                new AnnotatedBeanDefinitionReader(ctx).register(HardeningConfig.class);
                ClassPathBeanDefinitionScanner scanner = new ClassPathBeanDefinitionScanner(ctx);
                scanner.addExcludeFilter(new org.springframework.core.type.filter.RegexPatternTypeFilter(
                        java.util.regex.Pattern.compile(".*Tests.*")));
                scanner.scan(
                        "com.velan.production.shared.audit",
                        "com.velan.production.shared.cache",
                        "com.velan.production.shared.security",
                        "com.velan.production.iam.internal");
                ctx.refresh();

                DepartmentRepository deptRepo = ctx.getBean(DepartmentRepository.class);
                SectionRepository secRepo = ctx.getBean(SectionRepository.class);
                DepartmentService deptService = ctx.getBean(DepartmentService.class);
                SectionService secService = ctx.getBean(SectionService.class);
                UserManagementService userService = ctx.getBean(UserManagementService.class);
                UserAccessService accessService = ctx.getBean(UserAccessService.class);
                PermissionService permissionService = ctx.getBean(PermissionService.class);
                CacheManager cacheManager = ctx.getBean(CacheManager.class);

                // Seed an acting ADMIN
                UUID systemDeptId = countingJdbc.queryForObject(
                        "SELECT id FROM departments WHERE code = 'SYSTEM'", UUID.class);
                UUID adminRoleId = countingJdbc.queryForObject(
                        "SELECT id FROM roles WHERE name = 'ADMIN'", UUID.class);
                UUID adminId = UUID.randomUUID();
                countingJdbc.update("""
                        INSERT INTO users (id, name, login, password_hash, employee_id, department_id, active)
                        VALUES (?, 'Sys Admin', 'sys.admin', '$2a$04$dummy', 'EMP-ADM-0', ?, TRUE)
                        """, adminId, systemDeptId);
                countingJdbc.update("INSERT INTO user_roles (id, user_id, role_id) VALUES (?, ?, ?)",
                        UUID.randomUUID(), adminId, adminRoleId);
                AuthenticatedUser adminActor = new AuthenticatedUser(adminId, "EMP-ADM-0", List.of("ADMIN"), false);

                // 1. Cache verification for @Cacheable with Optional results (hit + empty + eviction after commit)
                DepartmentResponse dept = deptService.create("ENG", "Engineering");
                assertTrue(deptRepo.findById(UUID.randomUUID()).isEmpty());
                queryCount.set(0);
                assertTrue(deptRepo.findById(dept.id()).isPresent());
                assertTrue(deptRepo.findById(dept.id()).isPresent());
                assertEquals(1, queryCount.get(), "Second findById must hit DEPARTMENTS cache");
                assertNotNull(cacheManager.getCache(CacheNames.DEPARTMENTS).get(dept.id()));

                deptService.update(dept.id(), "ENG", "Engineering Updated");
                assertNull(cacheManager.getCache(CacheNames.DEPARTMENTS).get(dept.id()),
                        "DEPARTMENTS cache must evict after commit");

                SectionResponse sec = secService.create("MILL", "Milling");
                queryCount.set(0);
                assertTrue(secRepo.findById(sec.id()).isPresent());
                assertTrue(secRepo.findById(sec.id()).isPresent());
                assertEquals(1, queryCount.get(), "Second findById must hit SECTIONS cache");
                secService.update(sec.id(), "MILL", "Milling Updated");
                assertNull(cacheManager.getCache(CacheNames.SECTIONS).get(sec.id()),
                        "SECTIONS cache must evict after commit");

                // 2. Role grant cache + immediate visibility of per-user overrides
                UserCreatedResponse createdOp = userService.create(new CreateUserRequest(
                        "Op Hardening", "EMP-H0", dept.id(), null, "oph@velan.test",
                        "op.h0", "OPERATOR", List.of(sec.id())), adminId);
                UUID opId = createdOp.user().id();
                assertFalse(permissionService.hasPermission(opId, "QC_MEASUREMENTS_WRITE"));
                accessService.updateModuleAccess(opId, "QUALITY", ModuleTargetState.ALLOW, "Backup", adminActor);
                assertTrue(permissionService.hasPermission(opId, "QC_MEASUREMENTS_WRITE"),
                        "Override must be visible immediately on next PermissionService check");
                accessService.upsertPermissionOverride(opId, "QC_FLAG_RAISE", PermissionEffect.DENY, "No flag", adminActor);
                assertFalse(permissionService.hasPermission(opId, "QC_FLAG_RAISE"));
                accessService.deletePermissionOverride(opId, "QC_FLAG_RAISE", "Revert", adminActor);
                assertFalse(permissionService.hasPermission(opId, "QC_FLAG_RAISE"));

                // 3. Audit coverage & zero secret leakage across all state-changing ops
                userService.update(opId, new UpdateUserRequest(
                        "Op Hardening 2", "EMP-H0", dept.id(), "9999999999", "oph2@velan.test", "op.h0"));
                PasswordResetResponse resetRes = userService.resetPassword(opId, "Reset", adminId);
                userService.unlock(opId, "Unlock");
                userService.updateRole(opId, "PM", "Promote", adminId);
                userService.updateStatus(opId, false, "Deactivate", adminId);
                deptService.updateStatus(dept.id(), false, "Retire");
                secService.updateStatus(sec.id(), false, "Retire");

                List<String> auditActions = countingJdbc.queryForList(
                        "SELECT DISTINCT action FROM audit_logs", String.class);
                assertTrue(auditActions.containsAll(List.of(
                        "CREATE", "UPDATE", "STATUS_CHANGE", "PASSWORD_CHANGE", "REASSIGNMENT", "PERMISSION_OVERRIDE")));

                Integer leakedSecrets = countingJdbc.queryForObject("""
                        SELECT COUNT(*) FROM audit_logs
                        WHERE details::text LIKE ? OR details::text LIKE ? OR details::text LIKE '%$2a$%'
                        """, Integer.class,
                        "%" + createdOp.temporaryPassword() + "%",
                        "%" + resetRes.temporaryPassword() + "%");
                assertEquals(0, leakedSecrets);

                // 4. N+1 check: seed 100 users and verify constant query count for list(100) and getUserAccess
                UUID opRoleId = countingJdbc.queryForObject(
                        "SELECT id FROM roles WHERE name = 'OPERATOR'", UUID.class);
                List<Object[]> userBatch = new ArrayList<>(100);
                List<Object[]> roleBatch = new ArrayList<>(100);
                List<Object[]> secBatch = new ArrayList<>(100);
                for (int i = 1; i <= 100; i++) {
                    UUID uid = UUID.randomUUID();
                    userBatch.add(new Object[]{uid, "Bulk User " + i, "bulk.u" + i, "$2a$04$dummy",
                            "EMP-B" + i, systemDeptId});
                    roleBatch.add(new Object[]{UUID.randomUUID(), uid, opRoleId});
                    secBatch.add(new Object[]{UUID.randomUUID(), uid, sec.id()});
                }
                countingJdbc.batchUpdate("""
                        INSERT INTO users (id, name, login, password_hash, employee_id, department_id, active)
                        VALUES (?, ?, ?, ?, ?, ?, TRUE)
                        """, userBatch);
                countingJdbc.batchUpdate(
                        "INSERT INTO user_roles (id, user_id, role_id) VALUES (?, ?, ?)", roleBatch);
                countingJdbc.batchUpdate(
                        "INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", secBatch);

                queryCount.set(0);
                PageQuery.PageResult<UserSummaryResponse> page = userService.list(
                        0, 100, "name,asc", null, null, null, null, null);
                assertEquals(100, page.items().size());
                assertTrue(queryCount.get() <= 4,
                        "Expected constant query count (<=4) for 100-user page, got " + queryCount.get());

                queryCount.set(0);
                accessService.getUserAccess(opId);
                assertTrue(queryCount.get() <= 5,
                        "Expected constant query count (<=5) for getUserAccess, got " + queryCount.get());
            }
        });
    }

    private static void assertControllerPermissions(Class<?> controllerClass, String expectedPermission) {
        String expectedExpr = "@permissions.has('" + expectedPermission + "')";
        int endpointCount = 0;
        for (Method method : controllerClass.getDeclaredMethods()) {
            boolean isEndpoint = method.isAnnotationPresent(GetMapping.class)
                    || method.isAnnotationPresent(PostMapping.class)
                    || method.isAnnotationPresent(PutMapping.class)
                    || method.isAnnotationPresent(PatchMapping.class)
                    || method.isAnnotationPresent(DeleteMapping.class);
            if (!isEndpoint) {
                continue;
            }
            endpointCount++;
            PreAuthorize pre = method.getAnnotation(PreAuthorize.class);
            assertNotNull(pre, "Missing @PreAuthorize on " + controllerClass.getSimpleName() + "." + method.getName());
            assertEquals(expectedExpr, pre.value(),
                    "Wrong @PreAuthorize on " + controllerClass.getSimpleName() + "." + method.getName());
        }
        assertTrue(endpointCount > 0);
    }

    private static DataSource countingDataSource(DataSource delegate, AtomicInteger counter) {
        return (DataSource) java.lang.reflect.Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(delegate, args);
                    if ("getConnection".equals(method.getName()) && result instanceof java.sql.Connection c) {
                        return java.lang.reflect.Proxy.newProxyInstance(
                                java.sql.Connection.class.getClassLoader(),
                                new Class<?>[]{java.sql.Connection.class},
                                (cProxy, cMethod, cArgs) -> {
                                    if ("prepareStatement".equals(cMethod.getName())
                                            || "createStatement".equals(cMethod.getName())) {
                                        counter.incrementAndGet();
                                    }
                                    return cMethod.invoke(c, cArgs);
                                });
                    }
                    return result;
                });
    }

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @EnableCaching
    @EnableTransactionManagement
    @Import({CacheConfig.class})
    static class HardeningConfig {
    }
}
