package com.velan.production.shared.security;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app.security")
public record SecurityProperties(
        @NotNull @Valid JwtConfig jwt,
        @NotNull @Valid PasswordConfig password,
        @NotNull @Valid LockoutConfig lockout,
        @NotNull @Valid LoginRateLimitConfig loginRateLimit,
        @NotNull @Valid RefreshCleanupConfig refreshCleanup) {

    @ConstructorBinding
    public SecurityProperties {
        if (lockout == null) {
            lockout = new LockoutConfig(5, Duration.ofMinutes(15));
        }
        if (loginRateLimit == null) {
            loginRateLimit = new LoginRateLimitConfig(30);
        }
        if (refreshCleanup == null) {
            refreshCleanup = new RefreshCleanupConfig("0 0 3 * * *", Duration.ofDays(7));
        }
    }

    public SecurityProperties(JwtConfig jwt, PasswordConfig password) {
        this(jwt, password, new LockoutConfig(5, Duration.ofMinutes(15)),
                new LoginRateLimitConfig(30),
                new RefreshCleanupConfig("0 0 3 * * *", Duration.ofDays(7)));
    }

    public SecurityProperties(
            JwtConfig jwt,
            PasswordConfig password,
            LockoutConfig lockout,
            LoginRateLimitConfig loginRateLimit) {
        this(jwt, password, lockout, loginRateLimit, new RefreshCleanupConfig("0 0 3 * * *", Duration.ofDays(7)));
    }

    public record JwtConfig(
            String secret,
            @NotNull Duration accessTtl,
            @NotNull Duration refreshTtl,
            @NotNull Duration refreshAbsoluteMax) {

        public JwtConfig(String secret, Duration accessTtl, Duration refreshTtl) {
            this(secret, accessTtl, refreshTtl, Duration.ofHours(168));
        }

        @ConstructorBinding
        public JwtConfig {
            if (accessTtl == null) {
                accessTtl = Duration.ofHours(1);
            }
            if (refreshTtl == null) {
                refreshTtl = Duration.ofHours(12);
            }
            if (refreshAbsoluteMax == null) {
                refreshAbsoluteMax = Duration.ofHours(168);
            }
        }
    }

    public record PasswordConfig(
            @Min(4) @Max(31) int bcryptStrength) {

        public PasswordConfig {
            if (bcryptStrength == 0) {
                bcryptStrength = 12;
            }
        }
    }

    public record LockoutConfig(
            @Min(1) int maxAttempts,
            @NotNull Duration duration) {

        public LockoutConfig {
            if (maxAttempts == 0) {
                maxAttempts = 5;
            }
            if (duration == null) {
                duration = Duration.ofMinutes(15);
            }
        }
    }

    public record LoginRateLimitConfig(
            @Min(1) int perMinute) {

        public LoginRateLimitConfig {
            if (perMinute == 0) {
                perMinute = 30;
            }
        }
    }

    public record RefreshCleanupConfig(
            @NotBlank String cron,
            @NotNull Duration retention) {

        public RefreshCleanupConfig {
            if (cron == null || cron.isBlank()) {
                cron = "0 0 3 * * *";
            }
            if (retention == null) {
                retention = Duration.ofDays(7);
            }
        }
    }

    @AssertTrue(message = "app.security.refresh-cleanup.retention must not be shorter than app.security.jwt.refresh-absolute-max")
    public boolean isRefreshCleanupRetentionAtLeastAbsoluteMax() {
        if (refreshCleanup == null || refreshCleanup.retention() == null
                || jwt == null || jwt.refreshAbsoluteMax() == null) {
            return true;
        }
        return refreshCleanup.retention().compareTo(jwt.refreshAbsoluteMax()) >= 0;
    }
}
