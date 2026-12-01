package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.domain.RmConnectorMode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Typed feature flags and configuration for external integrations.
 * Both RM and ECR default to disabled in every profile.
 */
@Validated
@ConfigurationProperties(prefix = "app.integration")
public record IntegrationProperties(
        @NotNull @Valid RmProperties rm,
        @NotNull @Valid Toggle ecr) {

    public IntegrationProperties {
        if (rm == null) {
            rm = RmProperties.disabledDefaults();
        }
        if (ecr == null) {
            ecr = new Toggle(false);
        }
    }

    public static IntegrationProperties of(Toggle rm, Toggle ecr) {
        return new IntegrationProperties(rm != null && rm.enabled()
                ? RmProperties.liveDefaults()
                : RmProperties.disabledDefaults(), ecr);
    }

    public record RmProperties(
            boolean enabled,
            @NotNull RmConnectorMode mode,
            String baseUrl,
            String serviceAccountUsername,
            String serviceAccountPassword,
            @NotNull Duration pollInterval,
            @NotNull Duration connectTimeout,
            @NotNull Duration readTimeout,
            @Min(0) @Max(10) int retryAttempts,
            @NotNull Duration retryBackoff,
            @Min(1) int rawPayloadRetentionDays) {

        public static final Duration DEFAULT_POLL_INTERVAL = Duration.ofMinutes(5);
        public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(5);
        public static final Duration DEFAULT_READ_TIMEOUT = Duration.ofSeconds(15);
        public static final int DEFAULT_RETRY_ATTEMPTS = 3;
        public static final Duration DEFAULT_RETRY_BACKOFF = Duration.ofSeconds(2);
        public static final int DEFAULT_RAW_PAYLOAD_RETENTION_DAYS = 90;

        public RmProperties {
            if (mode == null) {
                mode = enabled ? RmConnectorMode.LIVE : RmConnectorMode.DISABLED;
            }
            if (pollInterval == null) {
                pollInterval = DEFAULT_POLL_INTERVAL;
            }
            if (connectTimeout == null) {
                connectTimeout = DEFAULT_CONNECT_TIMEOUT;
            }
            if (readTimeout == null) {
                readTimeout = DEFAULT_READ_TIMEOUT;
            }
            if (retryBackoff == null) {
                retryBackoff = DEFAULT_RETRY_BACKOFF;
            }
            if (rawPayloadRetentionDays == 0) {
                rawPayloadRetentionDays = DEFAULT_RAW_PAYLOAD_RETENTION_DAYS;
            }
        }

        public static RmProperties disabledDefaults() {
            return new RmProperties(
                    false, RmConnectorMode.DISABLED, null, null, null,
                    DEFAULT_POLL_INTERVAL, DEFAULT_CONNECT_TIMEOUT, DEFAULT_READ_TIMEOUT,
                    DEFAULT_RETRY_ATTEMPTS, DEFAULT_RETRY_BACKOFF, DEFAULT_RAW_PAYLOAD_RETENTION_DAYS);
        }

        public static RmProperties liveDefaults() {
            return new RmProperties(
                    true, RmConnectorMode.LIVE, null, null, null,
                    DEFAULT_POLL_INTERVAL, DEFAULT_CONNECT_TIMEOUT, DEFAULT_READ_TIMEOUT,
                    DEFAULT_RETRY_ATTEMPTS, DEFAULT_RETRY_BACKOFF, DEFAULT_RAW_PAYLOAD_RETENTION_DAYS);
        }

        public RmConnectorMode effectiveMode() {
            if (mode == RmConnectorMode.FAKE) {
                return RmConnectorMode.FAKE;
            }
            if (mode == RmConnectorMode.LIVE || enabled) {
                return RmConnectorMode.LIVE;
            }
            return RmConnectorMode.DISABLED;
        }

        @AssertTrue(message = "pollInterval, connectTimeout, readTimeout, and retryBackoff must be positive")
        public boolean isDurationsPositive() {
            return isPositive(pollInterval)
                    && isPositive(connectTimeout)
                    && isPositive(readTimeout)
                    && isPositive(retryBackoff);
        }

        @AssertTrue(message = "baseUrl must be a valid http(s) URL when provided")
        public boolean isBaseUrlValidWhenPresent() {
            if (baseUrl == null || baseUrl.isBlank()) {
                return true;
            }
            return baseUrl.startsWith("http://") || baseUrl.startsWith("https://");
        }

        private static boolean isPositive(Duration d) {
            return d != null && !d.isZero() && !d.isNegative();
        }
    }

    public record Toggle(boolean enabled) {
    }
}
