package com.velan.production.shared.security;

import com.velan.production.VelanProductionApplication;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecurityPropertiesValidationTests {

    @Test
    void retentionShorterThanRefreshAbsoluteMaxFailsStartupWithClearMessage() {
        Exception ex = assertThrows(Exception.class, () -> {
            try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(VelanProductionApplication.class)
                    .profiles("test")
                    .properties("server.port=0")
                    .run("--app.security.jwt.refresh-absolute-max=PT168H",
                            "--app.security.refresh-cleanup.retention=P6D")) {
                assertNotNull(ctx);
            }
        });
        String fullMessage = collectMessages(ex);
        assertTrue(fullMessage.contains("app.security.refresh-cleanup.retention"), fullMessage);
        assertTrue(fullMessage.contains("app.security.jwt.refresh-absolute-max"), fullMessage);
    }

    @Test
    void retentionEqualToOrGreaterThanRefreshAbsoluteMaxIsValid() {
        SecurityProperties equal = new SecurityProperties(
                new SecurityProperties.JwtConfig("s", Duration.ofHours(1), Duration.ofHours(12), Duration.ofHours(168)),
                new SecurityProperties.PasswordConfig(4),
                new SecurityProperties.LockoutConfig(5, Duration.ofMinutes(15)),
                new SecurityProperties.LoginRateLimitConfig(30),
                new SecurityProperties.RefreshCleanupConfig("0 0 3 * * *", Duration.ofDays(7)));
        assertTrue(equal.isRefreshCleanupRetentionAtLeastAbsoluteMax());

        SecurityProperties longer = new SecurityProperties(
                new SecurityProperties.JwtConfig("s", Duration.ofHours(1), Duration.ofHours(12), Duration.ofHours(168)),
                new SecurityProperties.PasswordConfig(4),
                new SecurityProperties.LockoutConfig(5, Duration.ofMinutes(15)),
                new SecurityProperties.LoginRateLimitConfig(30),
                new SecurityProperties.RefreshCleanupConfig("0 0 3 * * *", Duration.ofDays(14)));
        assertTrue(longer.isRefreshCleanupRetentionAtLeastAbsoluteMax());

        SecurityProperties shorter = new SecurityProperties(
                new SecurityProperties.JwtConfig("s", Duration.ofHours(1), Duration.ofHours(12), Duration.ofHours(168)),
                new SecurityProperties.PasswordConfig(4),
                new SecurityProperties.LockoutConfig(5, Duration.ofMinutes(15)),
                new SecurityProperties.LoginRateLimitConfig(30),
                new SecurityProperties.RefreshCleanupConfig("0 0 3 * * *", Duration.ofDays(6)));
        assertFalse(shorter.isRefreshCleanupRetentionAtLeastAbsoluteMax());
    }

    private static String collectMessages(Throwable ex) {
        StringBuilder sb = new StringBuilder();
        Throwable cur = ex;
        while (cur != null) {
            if (cur.getMessage() != null) {
                sb.append(cur.getMessage()).append('\n');
            }
            cur = cur.getCause();
        }
        return sb.toString();
    }
}
