package com.velan.production.iam.api;

import com.github.benmanes.caffeine.cache.Ticker;
import com.velan.production.iam.internal.application.AuthService;
import com.velan.production.iam.internal.infrastructure.JdbcAuthRepository;
import com.velan.production.shared.audit.AuditProperties;
import com.velan.production.shared.cache.CacheProperties;
import com.velan.production.shared.config.AppProperties;
import com.velan.production.shared.error.GlobalExceptionHandler;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.JwtService;
import com.velan.production.shared.security.PasswordPolicy;
import com.velan.production.shared.security.PermissionService;
import com.velan.production.shared.security.SecurityConfig;
import com.velan.production.shared.security.SecurityProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.AnnotatedBeanDefinitionReader;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(OutputCaptureExtension.class)
class AuthSessionIntegrationTests {

        private static final String TEST_SECRET = Base64.getEncoder()
                        .encodeToString("01234567890123456789012345678901".getBytes(StandardCharsets.UTF_8));
        private static final ObjectMapper MAPPER = new ObjectMapper();

        @Test
        void refreshValidRotationUpdatesFamilyAndReReadsRoles(CapturedOutput output) throws Exception {
                var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
                DatabaseTestSupport.withMigratedSchema(cfg, "velan_ref_ok", (conn, schema) -> {
                        try (Harness h = createHarness(cfg, schema)) {
                                UUID userId = seedUser(h.jdbc, "ref.user", "RefPass1", "EMP-R1", "Refresh User",
                                                "OPERATOR", true, false);
                                AuthTokens initial = login(h.mvc, "ref.user", "RefPass1");

                                // Change role in DB between login and refresh; refresh must re-read roles
                                UUID pmRoleId = h.jdbc.queryForObject("SELECT id FROM roles WHERE name = 'PM'",
                                                UUID.class);
                                h.jdbc.update("DELETE FROM user_roles WHERE user_id = ?", userId);
                                h.jdbc.update("INSERT INTO user_roles (id, user_id, role_id) VALUES (?, ?, ?)",
                                                UUID.randomUUID(), userId, pmRoleId);

                                h.now.set(h.now.get().plusSeconds(30));
                                MvcResult refRes = h.mvc.perform(post("/api/v1/auth/refresh")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content("{\"refreshToken\":\"" + initial.refreshToken() + "\"}"))
                                                .andExpect(status().isOk())
                                                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                                                .andExpect(jsonPath("$.user.roles[0]").value("PM"))
                                                .andReturn();

                                JsonNode refJson = MAPPER.readTree(refRes.getResponse().getContentAsString());
                                String newAccess = refJson.get("accessToken").asString();
                                String newRefresh = refJson.get("refreshToken").asString();
                                assertNotEquals(initial.refreshToken(), newRefresh);

                                Jwt decodedAccess = h.jwtService.validateAccessToken(newAccess);
                                assertEquals(List.of("PM"), decodedAccess.getClaimAsStringList("roles"));

                                String oldHash = sha256(initial.refreshToken());
                                String newHash = sha256(newRefresh);
                                UUID oldFamily = h.jdbc.queryForObject(
                                                "SELECT family_id FROM refresh_tokens WHERE token_hash = ?", UUID.class,
                                                oldHash);
                                UUID newFamily = h.jdbc.queryForObject(
                                                "SELECT family_id FROM refresh_tokens WHERE token_hash = ?", UUID.class,
                                                newHash);
                                assertEquals(oldFamily, newFamily);

                                UUID newRowId = h.jdbc.queryForObject(
                                                "SELECT id FROM refresh_tokens WHERE token_hash = ?", UUID.class,
                                                newHash);
                                UUID replacedBy = h.jdbc.queryForObject(
                                                "SELECT replaced_by FROM refresh_tokens WHERE token_hash = ?",
                                                UUID.class, oldHash);
                                assertEquals(newRowId, replacedBy);
                                assertNotNull(h.jdbc.queryForObject(
                                                "SELECT revoked_at FROM refresh_tokens WHERE token_hash = ?",
                                                java.sql.Timestamp.class, oldHash));

                                Integer auditCount = h.jdbc.queryForObject(
                                                "SELECT COUNT(*) FROM audit_logs WHERE action = 'TOKEN_REFRESH' AND actor_id = ?",
                                                Integer.class, userId);
                                assertEquals(1, auditCount);

                                String auditDetails = h.jdbc.queryForObject(
                                                "SELECT details::text FROM audit_logs WHERE action = 'TOKEN_REFRESH' AND actor_id = ?",
                                                String.class, userId);
                                assertFalse(auditDetails.contains(initial.refreshToken()));
                                assertFalse(auditDetails.contains(newRefresh));

                                assertFalse(output.getOut().contains(initial.refreshToken()));
                                assertFalse(output.getOut().contains(newRefresh));
                                assertFalse(output.getOut().contains("RefPass1"));
                        }
                });
        }

        @Test
        void refreshFailureModesReturnIdentical401AndReuseKillsFamily() throws Exception {
                var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
                DatabaseTestSupport.withMigratedSchema(cfg, "velan_ref_fail", (conn, schema) -> {
                        try (Harness h = createHarness(cfg, schema)) {
                                UUID userId = seedUser(h.jdbc, "reuse.user", "ReusePass1", "EMP-R2", "Reuse User",
                                                "OPERATOR", true, false);
                                AuthTokens t1 = login(h.mvc, "reuse.user", "ReusePass1");

                                // Rotate t1 -> t2
                                AuthTokens t2 = refresh(h.mvc, t1.refreshToken());

                                // 1. Reuse of rotated t1 -> 401 and kills family (so t2 also fails!)
                                MvcResult reuseRes = h.mvc.perform(post("/api/v1/auth/refresh")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content("{\"refreshToken\":\"" + t1.refreshToken() + "\"}"))
                                                .andExpect(status().isUnauthorized())
                                                .andReturn();
                                String baseline = normalizeError(reuseRes.getResponse().getContentAsString());

                                assertEquals(1, h.jdbc.queryForObject(
                                                "SELECT COUNT(*) FROM audit_logs WHERE action = 'TOKEN_REUSE_DETECTED' AND actor_id = ?",
                                                Integer.class, userId));
                                String reuseDetails = h.jdbc.queryForObject(
                                                "SELECT details::text FROM audit_logs WHERE action = 'TOKEN_REUSE_DETECTED' AND actor_id = ?",
                                                String.class, userId);
                                assertFalse(reuseDetails.contains(t1.refreshToken()));
                                assertFalse(reuseDetails.contains(t2.refreshToken()));

                                // Newest token t2 in the killed family must now also fail with identical 401
                                MvcResult t2AfterKill = h.mvc.perform(post("/api/v1/auth/refresh")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content("{\"refreshToken\":\"" + t2.refreshToken() + "\"}"))
                                                .andExpect(status().isUnauthorized())
                                                .andReturn();
                                assertEquals(baseline, normalizeError(t2AfterKill.getResponse().getContentAsString()));

                                // 2. Access token presented as refresh token -> identical 401
                                MvcResult wrongType = h.mvc.perform(post("/api/v1/auth/refresh")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content("{\"refreshToken\":\"" + t1.accessToken() + "\"}"))
                                                .andExpect(status().isUnauthorized())
                                                .andReturn();
                                assertEquals(baseline, normalizeError(wrongType.getResponse().getContentAsString()));

                                // 3. Tampered token -> identical 401
                                String tampered = t2.refreshToken().substring(0, t2.refreshToken().length() - 4)
                                                + "xxxx";
                                MvcResult tamperedRes = h.mvc.perform(post("/api/v1/auth/refresh")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content("{\"refreshToken\":\"" + tampered + "\"}"))
                                                .andExpect(status().isUnauthorized())
                                                .andReturn();
                                assertEquals(baseline, normalizeError(tamperedRes.getResponse().getContentAsString()));

                                // 4. Expired refresh token -> identical 401
                                h.now.set(h.now.get().plus(Duration.ofHours(13)));
                                String expiredRefresh = h.jwtService.issueRefreshToken(userId, "EMP-R2",
                                                List.of("OPERATOR"));
                                h.now.set(Instant.now());
                                MvcResult expiredRes = h.mvc.perform(post("/api/v1/auth/refresh")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content("{\"refreshToken\":\"" + expiredRefresh + "\"}"))
                                                .andExpect(status().isUnauthorized())
                                                .andReturn();
                                assertEquals(baseline, normalizeError(expiredRes.getResponse().getContentAsString()));

                                // 5. Inactive user -> revokes family and returns identical 401
                                AuthTokens fresh = login(h.mvc, "reuse.user", "ReusePass1");
                                h.jdbc.update("UPDATE users SET active = FALSE WHERE id = ?", userId);
                                MvcResult inactiveRes = h.mvc.perform(post("/api/v1/auth/refresh")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content("{\"refreshToken\":\"" + fresh.refreshToken() + "\"}"))
                                                .andExpect(status().isUnauthorized())
                                                .andReturn();
                                assertEquals(baseline, normalizeError(inactiveRes.getResponse().getContentAsString()));
                                assertNotNull(h.jdbc.queryForObject(
                                                "SELECT revoked_at FROM refresh_tokens WHERE token_hash = ?",
                                                java.sql.Timestamp.class, sha256(fresh.refreshToken())));
                        }
                });
        }

        @Test
        void refreshWorksUnderMustChangePasswordGate() throws Exception {
                var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
                DatabaseTestSupport.withMigratedSchema(cfg, "velan_ref_gate", (conn, schema) -> {
                        try (Harness h = createHarness(cfg, schema)) {
                                seedUser(h.jdbc, "gate.ref", "GatePass1", "EMP-G1", "Gate User", "OPERATOR", true,
                                                true);
                                AuthTokens tokens = login(h.mvc, "gate.ref", "GatePass1");
                                assertTrue(tokens.mustChangePassword());

                                h.mvc.perform(post("/api/v1/auth/refresh")
                                                .header("Authorization", "Bearer " + tokens.accessToken())
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content("{\"refreshToken\":\"" + tokens.refreshToken() + "\"}"))
                                                .andExpect(status().isOk())
                                                .andExpect(jsonPath("$.user.mustChangePassword").value(true));
                        }
                });
        }

        @Test
        void concurrentRefreshWithSameTokenAllowsOneAndRevokesFamily() throws Exception {
                var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
                DatabaseTestSupport.withMigratedSchema(cfg, "velan_ref_race", (conn, schema) -> {
                        try (Harness h = createHarness(cfg, schema)) {
                                UUID userId = seedUser(h.jdbc, "race.ref", "RacePass1", "EMP-RR", "Race Ref",
                                                "OPERATOR", true, false);
                                AuthTokens initial = login(h.mvc, "race.ref", "RacePass1");

                                CountDownLatch ready = new CountDownLatch(2);
                                CountDownLatch go = new CountDownLatch(1);
                                List<Integer> statuses = new ArrayList<>();
                                try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
                                        List<Future<Integer>> futures = new ArrayList<>();
                                        for (int i = 0; i < 2; i++) {
                                                futures.add(pool.submit(() -> {
                                                        ready.countDown();
                                                        go.await();
                                                        return h.mvc.perform(post("/api/v1/auth/refresh")
                                                                        .contentType(MediaType.APPLICATION_JSON)
                                                                        .content("{\"refreshToken\":\""
                                                                                        + initial.refreshToken()
                                                                                        + "\"}"))
                                                                        .andReturn()
                                                                        .getResponse()
                                                                        .getStatus();
                                                }));
                                        }
                                        ready.await();
                                        go.countDown();
                                        for (Future<Integer> f : futures) {
                                                statuses.add(f.get());
                                        }
                                }

                                assertEquals(1, statuses.stream().filter(s -> s == 200).count());
                                assertEquals(1, statuses.stream().filter(s -> s == 401).count());
                                assertEquals(0, h.jdbc.queryForObject(
                                                "SELECT COUNT(*) FROM refresh_tokens WHERE user_id = ? AND revoked_at IS NULL",
                                                Integer.class, userId));
                                assertEquals(1, h.jdbc.queryForObject(
                                                "SELECT COUNT(*) FROM audit_logs WHERE action = 'TOKEN_REUSE_DETECTED' AND actor_id = ?",
                                                Integer.class, userId));
                        }
                });
        }

        @Test
        void logoutRevokesFamilyOrAllSessionsIdempotentlyAndValidatesBlank() throws Exception {
                var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
                DatabaseTestSupport.withMigratedSchema(cfg, "velan_logout", (conn, schema) -> {
                        try (Harness h = createHarness(cfg, schema)) {
                                UUID userA = seedUser(h.jdbc, "log.a", "LogPass1", "EMP-LA", "User A", "OPERATOR", true,
                                                false);
                                UUID userB = seedUser(h.jdbc, "log.b", "LogPass1", "EMP-LB", "User B", "OPERATOR", true,
                                                false);

                                AuthTokens aSession1 = login(h.mvc, "log.a", "LogPass1");
                                AuthTokens aSession2 = login(h.mvc, "log.a", "LogPass1");
                                AuthTokens bSession1 = login(h.mvc, "log.b", "LogPass1");

                                // Blank / missing refreshToken -> 400 ERR_VALIDATION
                                h.mvc.perform(post("/api/v1/auth/logout")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content("{\"refreshToken\":\"\"}"))
                                                .andExpect(status().isBadRequest())
                                                .andExpect(jsonPath("$.code").value("ERR_VALIDATION"));

                                // Logout single family (aSession1): aSession2 and bSession1 remain active
                                h.mvc.perform(post("/api/v1/auth/logout")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content("{\"refreshToken\":\"" + aSession1.refreshToken() + "\"}"))
                                                .andExpect(status().isNoContent());

                                assertNotNull(h.jdbc.queryForObject(
                                                "SELECT revoked_at FROM refresh_tokens WHERE token_hash = ?",
                                                java.sql.Timestamp.class, sha256(aSession1.refreshToken())));
                                assertNull(h.jdbc.queryForObject(
                                                "SELECT revoked_at FROM refresh_tokens WHERE token_hash = ?",
                                                java.sql.Timestamp.class, sha256(aSession2.refreshToken())));
                                assertNull(h.jdbc.queryForObject(
                                                "SELECT revoked_at FROM refresh_tokens WHERE token_hash = ?",
                                                java.sql.Timestamp.class, sha256(bSession1.refreshToken())));

                                assertEquals(1, h.jdbc.queryForObject(
                                                "SELECT COUNT(*) FROM audit_logs WHERE action = 'LOGOUT' AND actor_id = ?",
                                                Integer.class, userA));

                                // Idempotent 204 for already-revoked, unknown, malformed, expired -> no new
                                // LOGOUT audit
                                String expiredRefresh = h.jwtService.issueRefreshToken(userA, "EMP-LA",
                                                List.of("OPERATOR"));
                                for (String token : List.of(aSession1.refreshToken(), expiredRefresh, "not-a-jwt")) {
                                        h.mvc.perform(post("/api/v1/auth/logout")
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content("{\"refreshToken\":\"" + token + "\"}"))
                                                        .andExpect(status().isNoContent());
                                }
                                assertEquals(1, h.jdbc.queryForObject(
                                                "SELECT COUNT(*) FROM audit_logs WHERE action = 'LOGOUT'",
                                                Integer.class));

                                // allSessions=true for userA revokes aSession2 (and aSession3) but NOT userB's
                                // bSession1
                                AuthTokens aSession3 = login(h.mvc, "log.a", "LogPass1");
                                h.mvc.perform(post("/api/v1/auth/logout")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content("{\"refreshToken\":\"" + aSession2.refreshToken()
                                                                + "\",\"allSessions\":true}"))
                                                .andExpect(status().isNoContent());

                                assertEquals(0, h.jdbc.queryForObject(
                                                "SELECT COUNT(*) FROM refresh_tokens WHERE user_id = ? AND revoked_at IS NULL",
                                                Integer.class, userA));
                                assertEquals(1, h.jdbc.queryForObject(
                                                "SELECT COUNT(*) FROM refresh_tokens WHERE user_id = ? AND revoked_at IS NULL",
                                                Integer.class, userB));
                                assertNotNull(aSession3);
                        }
                });
        }

        @Test
        void changePasswordSuccessResetsStateRevokesOldTokensAndRejectsOldAccessTokens(CapturedOutput output)
                        throws Exception {
                var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
                DatabaseTestSupport.withMigratedSchema(cfg, "velan_chpwd_ok", (conn, schema) -> {
                        try (Harness h = createHarness(cfg, schema)) {
                                UUID userId = seedUser(h.jdbc, "cp.user", "OldPass1", "EMP-CP1", "Change User",
                                                "OPERATOR", true, true);
                                h.jdbc.update("UPDATE users SET failed_login_count = 2 WHERE id = ?", userId);

                                AuthTokens before = login(h.mvc, "cp.user", "OldPass1");
                                assertTrue(before.mustChangePassword());

                                // Advance clock by 2 seconds so new iat > old iat
                                h.now.set(h.now.get().plusSeconds(2));

                                MvcResult cpRes = h.mvc.perform(post("/api/v1/auth/change-password")
                                                .header("Authorization", "Bearer " + before.accessToken())
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content("{\"currentPassword\":\"OldPass1\",\"newPassword\":\"NewPass2\"}"))
                                                .andExpect(status().isOk())
                                                .andExpect(jsonPath("$.user.mustChangePassword").value(false))
                                                .andReturn();

                                JsonNode cpJson = MAPPER.readTree(cpRes.getResponse().getContentAsString());
                                String newAccess = cpJson.get("accessToken").asString();
                                String newRefresh = cpJson.get("refreshToken").asString();

                                // DB flags reset and hash changed
                                assertEquals(false, h.jdbc.queryForObject(
                                                "SELECT must_change_password FROM users WHERE id = ?", Boolean.class,
                                                userId));
                                assertEquals(0, h.jdbc.queryForObject(
                                                "SELECT failed_login_count FROM users WHERE id = ?", Integer.class,
                                                userId));
                                assertNotNull(h.jdbc.queryForObject(
                                                "SELECT password_changed_at FROM users WHERE id = ?",
                                                java.sql.Timestamp.class, userId));

                                // Old refresh token fails
                                h.mvc.perform(post("/api/v1/auth/refresh")
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content("{\"refreshToken\":\"" + before.refreshToken() + "\"}"))
                                                .andExpect(status().isUnauthorized());

                                // Old access token (issued before password_changed_at) is rejected with 401
                                h.mvc.perform(get("/api/v1/auth/me")
                                                .header("Authorization", "Bearer " + before.accessToken()))
                                                .andExpect(status().isUnauthorized())
                                                .andExpect(jsonPath("$.code").value("ERR_UNAUTHORIZED"));

                                // New access token and new refresh token work
                                h.mvc.perform(get("/api/v1/auth/me")
                                                .header("Authorization", "Bearer " + newAccess))
                                                .andExpect(status().isOk())
                                                .andExpect(jsonPath("$.user.mustChangePassword").value(false));
                                refresh(h.mvc, newRefresh);

                                // Audit recorded without secrets
                                String auditDetails = h.jdbc.queryForObject(
                                                "SELECT details::text FROM audit_logs WHERE action = 'PASSWORD_CHANGE' AND actor_id = ?",
                                                String.class, userId);
                                assertTrue(auditDetails.contains("revokedCount"));
                                assertFalse(auditDetails.contains("OldPass1"));
                                assertFalse(auditDetails.contains("NewPass2"));

                                assertFalse(output.getOut().contains("OldPass1"));
                                assertFalse(output.getOut().contains("NewPass2"));
                        }
                });
        }

        @Test
        void changePasswordValidationErrorsDoNotModifyLockoutOrPassword() throws Exception {
                var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
                DatabaseTestSupport.withMigratedSchema(cfg, "velan_chpwd_val", (conn, schema) -> {
                        try (Harness h = createHarness(cfg, schema)) {
                                UUID userId = seedUser(h.jdbc, "cp.val", "ValidPass1", "EMP-CPV", "Val User",
                                                "OPERATOR", true, false);
                                AuthTokens tokens = login(h.mvc, "cp.val", "ValidPass1");

                                // Wrong current password -> 400 INVALID_CURRENT_PASSWORD, no lockout increment
                                h.mvc.perform(post("/api/v1/auth/change-password")
                                                .header("Authorization", "Bearer " + tokens.accessToken())
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content("{\"currentPassword\":\"WrongCurr1\",\"newPassword\":\"NewPass2\"}"))
                                                .andExpect(status().isBadRequest())
                                                .andExpect(jsonPath("$.code").value("ERR_VALIDATION"))
                                                .andExpect(jsonPath("$.fieldErrors[0].field").value("currentPassword"))
                                                .andExpect(jsonPath("$.fieldErrors[0].code")
                                                                .value("INVALID_CURRENT_PASSWORD"));
                                assertEquals(0, h.jdbc.queryForObject(
                                                "SELECT failed_login_count FROM users WHERE id = ?", Integer.class,
                                                userId));

                                // Policy violations on newPassword
                                Map<String, String> cases = Map.of(
                                                "", PasswordPolicy.CODE_REQUIRED,
                                                "short1", PasswordPolicy.CODE_TOO_SHORT,
                                                "A1" + "x".repeat(75), PasswordPolicy.CODE_TOO_LONG,
                                                "12345678", PasswordPolicy.CODE_MISSING_LETTER,
                                                "abcdefgh", PasswordPolicy.CODE_MISSING_DIGIT,
                                                "cp.val", PasswordPolicy.CODE_EQUALS_LOGIN,
                                                "EMP-CPV", PasswordPolicy.CODE_EQUALS_EMPLOYEE_ID,
                                                "ValidPass1", PasswordPolicy.CODE_EQUALS_CURRENT);
                                for (var entry : cases.entrySet()) {
                                        String newPwd = entry.getKey();
                                        String expectedCode = entry.getValue();
                                        String body = MAPPER.writeValueAsString(Map.of(
                                                        "currentPassword", "ValidPass1",
                                                        "newPassword", newPwd));
                                        MvcResult res = h.mvc.perform(post("/api/v1/auth/change-password")
                                                        .header("Authorization", "Bearer " + tokens.accessToken())
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content(body))
                                                        .andExpect(status().isBadRequest())
                                                        .andExpect(jsonPath("$.code").value("ERR_VALIDATION"))
                                                        .andExpect(jsonPath("$.fieldErrors[0].field")
                                                                        .value("newPassword"))
                                                        .andReturn();
                                        String responseBody = res.getResponse().getContentAsString();
                                        assertTrue(responseBody.contains(expectedCode),
                                                        "Expected " + expectedCode + " in " + responseBody);
                                        if (!newPwd.isEmpty()) {
                                                assertFalse(responseBody.contains(newPwd));
                                        }
                                }
                        }
                });
        }

        @Test
        void meReturnsProfileEffectivePermissionsAndSectionScopeUnderGateAndRequiresAuth() throws Exception {
                var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
                DatabaseTestSupport.withMigratedSchema(cfg, "velan_me", (conn, schema) -> {
                        try (Harness h = createHarness(cfg, schema)) {
                                // Unauthenticated -> 401
                                h.mvc.perform(get("/api/v1/auth/me"))
                                                .andExpect(status().isUnauthorized())
                                                .andExpect(jsonPath("$.code").value("ERR_UNAUTHORIZED"));

                                UUID userId = seedUser(h.jdbc, "me.user", "MePass123", "EMP-ME", "Me User", "OPERATOR",
                                                true, true);
                                // Add a second role (QC) + ALLOW override + DENY override
                                UUID qcRoleId = h.jdbc.queryForObject("SELECT id FROM roles WHERE name = 'QC'",
                                                UUID.class);
                                h.jdbc.update("INSERT INTO user_roles (id, user_id, role_id) VALUES (?, ?, ?)",
                                                UUID.randomUUID(), userId, qcRoleId);
                                h.jdbc.update("INSERT INTO user_permission_overrides (id, user_id, permission, effect, granted_by) VALUES (?, ?, 'SC_EDIT', 'ALLOW', ?)",
                                                UUID.randomUUID(), userId, userId);
                                h.jdbc.update("INSERT INTO user_permission_overrides (id, user_id, permission, effect, granted_by) VALUES (?, ?, 'OPERATOR_MEASUREMENTS_WRITE', 'DENY', ?)",
                                                UUID.randomUUID(), userId, userId);

                                AuthTokens tokens = login(h.mvc, "me.user", "MePass123");

                                // Fail-closed empty section scope for OPERATOR/QC with 0 sections + works under gate
                                MvcResult meAll = h.mvc.perform(get("/api/v1/auth/me")
                                                .header("Authorization", "Bearer " + tokens.accessToken()))
                                                .andExpect(status().isOk())
                                                .andExpect(jsonPath("$.user.id").value(userId.toString()))
                                                .andExpect(jsonPath("$.user.employeeCode").value("EMP-ME"))
                                                .andExpect(jsonPath("$.user.mustChangePassword").value(true))
                                                .andExpect(jsonPath("$.sectionScope.allSections").value(false))
                                                .andExpect(jsonPath("$.sectionScope.sectionIds.length()").value(0))
                                                .andReturn();

                                JsonNode meJson = MAPPER.readTree(meAll.getResponse().getContentAsString());
                                Set<String> returnedPerms = new java.util.HashSet<>();
                                meJson.get("permissions").forEach(n -> returnedPerms.add(n.asString()));

                                PermissionService permSvc = h.ctx.getBean(PermissionService.class);
                                List<String> allCandidates = h.jdbc.queryForList(
                                                "SELECT DISTINCT permission FROM role_permissions UNION SELECT DISTINCT permission FROM user_permission_overrides",
                                                String.class);
                                for (String code : allCandidates) {
                                        assertEquals(permSvc.hasPermission(userId, code), returnedPerms.contains(code),
                                                        "Mismatch for permission " + code);
                                }
                                assertTrue(returnedPerms.contains("SC_EDIT"));
                                assertFalse(returnedPerms.contains("OPERATOR_MEASUREMENTS_WRITE"));

                                // Restricted section scope case
                                UUID sectionId = UUID.randomUUID();
                                h.jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC-1', 'Section 1')",
                                                sectionId);
                                h.jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)",
                                                UUID.randomUUID(), userId, sectionId);

                                h.mvc.perform(get("/api/v1/auth/me")
                                                .header("Authorization", "Bearer " + tokens.accessToken()))
                                                .andExpect(status().isOk())
                                                .andExpect(jsonPath("$.sectionScope.allSections").value(false))
                                                .andExpect(jsonPath("$.sectionScope.sectionIds[0]")
                                                                .value(sectionId.toString()));
                        }
                });
        }

        private static AuthTokens login(MockMvc mvc, String login, String password) throws Exception {
                MvcResult res = mvc.perform(post("/api/v1/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"login\":\"" + login + "\",\"password\":\"" + password + "\"}"))
                                .andExpect(status().isOk())
                                .andReturn();
                JsonNode json = MAPPER.readTree(res.getResponse().getContentAsString());
                return new AuthTokens(
                                json.get("accessToken").asString(),
                                json.get("refreshToken").asString(),
                                json.get("user").get("mustChangePassword").asBoolean());
        }

        private static AuthTokens refresh(MockMvc mvc, String refreshToken) throws Exception {
                MvcResult res = mvc.perform(post("/api/v1/auth/refresh")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                                .andExpect(status().isOk())
                                .andReturn();
                JsonNode json = MAPPER.readTree(res.getResponse().getContentAsString());
                return new AuthTokens(
                                json.get("accessToken").asString(),
                                json.get("refreshToken").asString(),
                                json.get("user").get("mustChangePassword").asBoolean());
        }

        private static UUID seedUser(
                        JdbcTemplate jdbc,
                        String login,
                        String rawPassword,
                        String employeeId,
                        String name,
                        String roleName,
                        boolean active,
                        boolean mustChange) {
                UUID deptId = jdbc.queryForObject("SELECT id FROM departments WHERE code = 'SYSTEM'", UUID.class);
                UUID roleId = jdbc.queryForObject("SELECT id FROM roles WHERE name = ?", UUID.class, roleName);
                UUID userId = UUID.randomUUID();
                String hash = new BCryptPasswordEncoder(4).encode(rawPassword);
                jdbc.update("""
                                INSERT INTO users (id, name, login, password_hash, employee_id, department_id, active, must_change_password)
                                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                                """,
                                userId, name, login, hash, employeeId, deptId, active, mustChange);
                jdbc.update("INSERT INTO user_roles (id, user_id, role_id) VALUES (?, ?, ?)",
                                UUID.randomUUID(), userId, roleId);
                return userId;
        }

        private static String normalizeError(String jsonBody) {
                JsonNode node = MAPPER.readTree(jsonBody);
                return node.get("status").asInt() + "|" + node.get("code").asString() + "|"
                                + node.get("message").asString()
                                + "|" + node.get("fieldErrors").toString();
        }

        private static String sha256(String value) throws Exception {
                byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
                return HexFormat.of().formatHex(digest);
        }

        private static Harness createHarness(DatabaseTestSupport.DbConfig cfg, String schema) {
                javax.sql.DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
                JdbcTemplate jdbc = new JdbcTemplate(ds);
                DataSourceTransactionManager txManager = new DataSourceTransactionManager(ds);
                AtomicReference<Instant> now = new AtomicReference<>(Instant.now().truncatedTo(ChronoUnit.SECONDS));
                Clock clock = new Clock() {
                        @Override
                        public ZoneId getZone() {
                                return ZoneOffset.UTC;
                        }

                        @Override
                        public Clock withZone(ZoneId zone) {
                                return this;
                        }

                        @Override
                        public Instant instant() {
                                return now.get();
                        }
                };
                SecurityProperties secProps = new SecurityProperties(
                                new SecurityProperties.JwtConfig(TEST_SECRET, Duration.ofHours(1),
                                                Duration.ofHours(12)),
                                new SecurityProperties.PasswordConfig(4),
                                new SecurityProperties.LockoutConfig(5, Duration.ofMinutes(15)),
                                new SecurityProperties.LoginRateLimitConfig(100));
                AppProperties appProps = new AppProperties(
                                "UTC",
                                new AppProperties.CorsProperties(List.of("http://localhost:5173"), false));

                GenericWebApplicationContext ctx = new GenericWebApplicationContext(new MockServletContext());
                ctx.setEnvironment(new MockEnvironment().withProperty("spring.profiles.active", "test"));
                ctx.registerBean(JdbcTemplate.class, () -> jdbc);
                ctx.registerBean(PlatformTransactionManager.class, () -> txManager);
                ctx.registerBean(SecurityProperties.class, () -> secProps);
                ctx.registerBean(AppProperties.class, () -> appProps);
                ctx.registerBean(AuditProperties.class, () -> new AuditProperties(
                                List.of("password", "passwordHash", "password_hash", "token", "secret")));
                ctx.registerBean(CacheProperties.class,
                                () -> new CacheProperties(Duration.ofMinutes(10), 1000, Map.of()));
                ctx.registerBean(Ticker.class, Ticker::systemTicker);
                ctx.registerBean(ObjectMapper.class, () -> new ObjectMapper());
                ctx.registerBean(Clock.class, () -> clock);
                new AnnotatedBeanDefinitionReader(ctx).register(
                                WebMvcTxConfig.class,
                                SecurityConfig.class,
                                GlobalExceptionHandler.class,
                                JdbcAuthRepository.class,
                                AuthService.class,
                                AuthController.class);
                ClassPathBeanDefinitionScanner scanner = new ClassPathBeanDefinitionScanner(ctx);
                scanner.addExcludeFilter(new org.springframework.core.type.filter.RegexPatternTypeFilter(
                                java.util.regex.Pattern.compile(".*Tests.*")));
                scanner.scan(
                                "com.velan.production.shared.audit",
                                "com.velan.production.shared.security",
                                "com.velan.production.shared.cache");
                ctx.refresh();

                MockMvc mvc = MockMvcBuilders.webAppContextSetup(ctx)
                                .addFilters(ctx.getBean("springSecurityFilterChain", FilterChainProxy.class))
                                .build();
                return new Harness(ctx, mvc, jdbc, ctx.getBean(JwtService.class), now);
        }

        @EnableWebMvc
        @EnableWebSecurity
        @EnableTransactionManagement
        static class WebMvcTxConfig {
        }

        private record AuthTokens(String accessToken, String refreshToken, boolean mustChangePassword) {
        }

        private record Harness(
                        GenericWebApplicationContext ctx,
                        MockMvc mvc,
                        JdbcTemplate jdbc,
                        JwtService jwtService,
                        AtomicReference<Instant> now) implements AutoCloseable {
                @Override
                public void close() {
                        ctx.close();
                }
        }
}
