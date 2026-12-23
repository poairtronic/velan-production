package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.domain.EcrConnectorMode;
import com.velan.production.integration.api.domain.RmConnectorMode;
import com.velan.production.integration.api.domain.RmContractVersion;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.validation.annotation.Validated;

/**
 * Typed feature flags and configuration for external integrations.
 * Both RM and ECR default to disabled in every profile.
 */
@Validated
@ConfigurationProperties(prefix = "app.integration")
public record IntegrationProperties(
        @NotNull @Valid RmProperties rm,
        @NotNull @Valid EcrProperties ecr) {

    @ConstructorBinding
    public IntegrationProperties {
        if (rm == null) {
            rm = RmProperties.disabledDefaults();
        }
        if (ecr == null) {
            ecr = EcrProperties.disabledDefaults();
        }
    }

    /**
     * Backward-compatible constructor for callers passing the legacy {@link Toggle} for ECR.
     */
    public IntegrationProperties(RmProperties rm, Toggle ecr) {
        this(rm, ecr != null && ecr.enabled()
                ? EcrProperties.liveDefaults()
                : EcrProperties.disabledDefaults());
    }

    public static IntegrationProperties of(Toggle rm, Toggle ecr) {
        RmProperties rmProps = rm != null && rm.enabled()
                ? RmProperties.liveDefaults()
                : RmProperties.disabledDefaults();
        EcrProperties ecrProps = ecr != null && ecr.enabled()
                ? EcrProperties.liveDefaults()
                : EcrProperties.disabledDefaults();
        return new IntegrationProperties(rmProps, ecrProps);
    }

    public record RmProperties(
            boolean enabled,
            @NotNull RmConnectorMode mode,
            String baseUrl,
            String serviceAccountUsername,
            String serviceAccountPassword,
            String integrationKey,
            @NotNull Duration pollInterval,
            @NotNull Duration connectTimeout,
            @NotNull Duration readTimeout,
            @Min(0) @Max(10) int retryAttempts,
            @NotNull Duration retryBackoff,
            @Min(1) int rawPayloadRetentionDays,
            RmContractVersion contract,
            @NotNull @Valid RmIntakeProperties intake) {

        public static final Duration DEFAULT_POLL_INTERVAL = Duration.ofMinutes(5);
        public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(5);
        public static final Duration DEFAULT_READ_TIMEOUT = Duration.ofSeconds(15);
        public static final int DEFAULT_RETRY_ATTEMPTS = 3;
        public static final Duration DEFAULT_RETRY_BACKOFF = Duration.ofSeconds(2);
        public static final int DEFAULT_RAW_PAYLOAD_RETENTION_DAYS = 90;
        public static final RmContractVersion DEFAULT_CONTRACT = RmContractVersion.LEGACY;

        public RmProperties(
                boolean enabled,
                RmConnectorMode mode,
                String baseUrl,
                String serviceAccountUsername,
                String serviceAccountPassword,
                Duration pollInterval,
                Duration connectTimeout,
                Duration readTimeout,
                int retryAttempts,
                Duration retryBackoff,
                int rawPayloadRetentionDays) {
            this(enabled, mode, baseUrl, serviceAccountUsername, serviceAccountPassword,
                    pollInterval, connectTimeout, readTimeout, retryAttempts, retryBackoff,
                    rawPayloadRetentionDays, DEFAULT_CONTRACT, RmIntakeProperties.disabledDefaults());
        }

        public RmProperties(
                boolean enabled,
                RmConnectorMode mode,
                String baseUrl,
                String serviceAccountUsername,
                String serviceAccountPassword,
                Duration pollInterval,
                Duration connectTimeout,
                Duration readTimeout,
                int retryAttempts,
                Duration retryBackoff,
                int rawPayloadRetentionDays,
                RmContractVersion contract) {
            this(enabled, mode, baseUrl, serviceAccountUsername, serviceAccountPassword,
                    pollInterval, connectTimeout, readTimeout, retryAttempts, retryBackoff,
                    rawPayloadRetentionDays, contract, RmIntakeProperties.disabledDefaults());
        }

        public RmProperties(
                boolean enabled,
                RmConnectorMode mode,
                String baseUrl,
                String serviceAccountUsername,
                String serviceAccountPassword,
                Duration pollInterval,
                Duration connectTimeout,
                Duration readTimeout,
                int retryAttempts,
                Duration retryBackoff,
                int rawPayloadRetentionDays,
                RmContractVersion contract,
                RmIntakeProperties intake) {
            this(enabled, mode, baseUrl, serviceAccountUsername, serviceAccountPassword, null,
                    pollInterval, connectTimeout, readTimeout, retryAttempts, retryBackoff,
                    rawPayloadRetentionDays, contract, intake);
        }

        @ConstructorBinding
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
            if (contract == null) {
                contract = DEFAULT_CONTRACT;
            }
            if (intake == null) {
                intake = RmIntakeProperties.disabledDefaults();
            }
        }

        public static RmProperties disabledDefaults() {
            return new RmProperties(
                    false, RmConnectorMode.DISABLED, null, null, null,
                    DEFAULT_POLL_INTERVAL, DEFAULT_CONNECT_TIMEOUT, DEFAULT_READ_TIMEOUT,
                    DEFAULT_RETRY_ATTEMPTS, DEFAULT_RETRY_BACKOFF, DEFAULT_RAW_PAYLOAD_RETENTION_DAYS,
                    DEFAULT_CONTRACT, RmIntakeProperties.disabledDefaults());
        }

        public static RmProperties liveDefaults() {
            return new RmProperties(
                    true, RmConnectorMode.LIVE, null, null, null,
                    DEFAULT_POLL_INTERVAL, DEFAULT_CONNECT_TIMEOUT, DEFAULT_READ_TIMEOUT,
                    DEFAULT_RETRY_ATTEMPTS, DEFAULT_RETRY_BACKOFF, DEFAULT_RAW_PAYLOAD_RETENTION_DAYS,
                    DEFAULT_CONTRACT, RmIntakeProperties.disabledDefaults());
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
    }

    public record RmIntakeProperties(
            boolean enabled,
            @NotNull Duration pollInterval,
            @Min(1) @Max(200) int batchSize,
            @NotNull Duration timeBudget,
            @Min(0) @Max(20) int maxRetries,
            @NotNull Duration absenceGracePeriod) {

        public static final Duration DEFAULT_POLL_INTERVAL = Duration.ofSeconds(30);
        public static final int DEFAULT_BATCH_SIZE = 20;
        public static final Duration DEFAULT_TIME_BUDGET = Duration.ofSeconds(20);
        public static final int DEFAULT_MAX_RETRIES = 3;
        public static final Duration DEFAULT_ABSENCE_GRACE_PERIOD = Duration.ofMinutes(10);

        public RmIntakeProperties(
                boolean enabled,
                Duration pollInterval,
                int batchSize,
                Duration timeBudget,
                int maxRetries) {
            this(enabled, pollInterval, batchSize, timeBudget, maxRetries, DEFAULT_ABSENCE_GRACE_PERIOD);
        }

        @ConstructorBinding
        public RmIntakeProperties {
            if (pollInterval == null) {
                pollInterval = DEFAULT_POLL_INTERVAL;
            }
            if (batchSize == 0) {
                batchSize = DEFAULT_BATCH_SIZE;
            }
            if (timeBudget == null) {
                timeBudget = DEFAULT_TIME_BUDGET;
            }
            if (absenceGracePeriod == null) {
                absenceGracePeriod = DEFAULT_ABSENCE_GRACE_PERIOD;
            }
        }

        public static RmIntakeProperties disabledDefaults() {
            return new RmIntakeProperties(
                    false, DEFAULT_POLL_INTERVAL, DEFAULT_BATCH_SIZE,
                    DEFAULT_TIME_BUDGET, DEFAULT_MAX_RETRIES, DEFAULT_ABSENCE_GRACE_PERIOD);
        }

        @AssertTrue(message = "RM intake pollInterval, timeBudget, and absenceGracePeriod must be positive")
        public boolean isDurationsPositive() {
            return isPositive(pollInterval) && isPositive(timeBudget) && isPositive(absenceGracePeriod);
        }
    }

    public record EcrProperties(
            boolean enabled,
            @NotNull EcrConnectorMode mode,
            String baseUrl,
            String internalSecret,
            @NotNull Duration connectTimeout,
            @NotNull Duration readTimeout,
            @NotNull Duration pollInterval,
            @NotEmpty List<Duration> retryDelays,
            @Min(1) @Max(200) int batchSize,
            @NotNull Duration staleInFlightAfter,
            @NotNull Duration enqueueSweepInterval,
            boolean enqueueSweepEnabled,
            @Min(1) @Max(150) int enqueueSweepBatchSize) {

        public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(5);
        public static final Duration DEFAULT_READ_TIMEOUT = Duration.ofSeconds(20);
        public static final Duration DEFAULT_POLL_INTERVAL = Duration.ofSeconds(10);
        public static final List<Duration> DEFAULT_RETRY_DELAYS = List.of(
                Duration.ofSeconds(10),
                Duration.ofSeconds(30),
                Duration.ofMinutes(2),
                Duration.ofMinutes(5));
        public static final int DEFAULT_BATCH_SIZE = 5;
        public static final Duration DEFAULT_STALE_IN_FLIGHT_AFTER = Duration.ofMinutes(2);
        public static final Duration DEFAULT_ENQUEUE_SWEEP_INTERVAL = Duration.ofMinutes(5);
        public static final boolean DEFAULT_ENQUEUE_SWEEP_ENABLED = true;
        public static final int DEFAULT_ENQUEUE_SWEEP_BATCH_SIZE = 150;
        public static final int MAX_ENQUEUE_SWEEP_BATCH_SIZE = 150;
        public static final double MAX_DISPATCH_RATE_PER_MINUTE = 50.0;
        public static final Duration STALE_SAFETY_MARGIN = Duration.ofSeconds(10);

        public EcrProperties(
                boolean enabled,
                EcrConnectorMode mode,
                String baseUrl,
                String internalSecret,
                Duration connectTimeout,
                Duration readTimeout,
                Duration pollInterval,
                List<Duration> retryDelays,
                int batchSize,
                Duration staleInFlightAfter) {
            this(
                    enabled, mode, baseUrl, internalSecret, connectTimeout, readTimeout,
                    pollInterval, retryDelays, batchSize, staleInFlightAfter,
                    DEFAULT_ENQUEUE_SWEEP_INTERVAL, DEFAULT_ENQUEUE_SWEEP_ENABLED, DEFAULT_ENQUEUE_SWEEP_BATCH_SIZE);
        }

        @ConstructorBinding
        public EcrProperties {
            if (mode == null) {
                mode = enabled ? EcrConnectorMode.LIVE : EcrConnectorMode.DISABLED;
            }
            if (connectTimeout == null) {
                connectTimeout = DEFAULT_CONNECT_TIMEOUT;
            }
            if (readTimeout == null) {
                readTimeout = DEFAULT_READ_TIMEOUT;
            }
            if (pollInterval == null) {
                pollInterval = DEFAULT_POLL_INTERVAL;
            }
            if (retryDelays == null) {
                retryDelays = DEFAULT_RETRY_DELAYS;
            } else {
                retryDelays = List.copyOf(retryDelays);
            }
            if (staleInFlightAfter == null) {
                staleInFlightAfter = DEFAULT_STALE_IN_FLIGHT_AFTER;
            }
            if (enqueueSweepInterval == null) {
                enqueueSweepInterval = DEFAULT_ENQUEUE_SWEEP_INTERVAL;
            }
            if (enqueueSweepBatchSize == 0) {
                enqueueSweepBatchSize = DEFAULT_ENQUEUE_SWEEP_BATCH_SIZE;
            }
        }

        public static EcrProperties disabledDefaults() {
            return new EcrProperties(
                    false, EcrConnectorMode.DISABLED, null, null,
                    DEFAULT_CONNECT_TIMEOUT, DEFAULT_READ_TIMEOUT, DEFAULT_POLL_INTERVAL,
                    DEFAULT_RETRY_DELAYS, DEFAULT_BATCH_SIZE, DEFAULT_STALE_IN_FLIGHT_AFTER,
                    DEFAULT_ENQUEUE_SWEEP_INTERVAL, DEFAULT_ENQUEUE_SWEEP_ENABLED, DEFAULT_ENQUEUE_SWEEP_BATCH_SIZE);
        }

        public static EcrProperties liveDefaults() {
            return new EcrProperties(
                    true, EcrConnectorMode.LIVE, null, null,
                    DEFAULT_CONNECT_TIMEOUT, DEFAULT_READ_TIMEOUT, DEFAULT_POLL_INTERVAL,
                    DEFAULT_RETRY_DELAYS, DEFAULT_BATCH_SIZE, DEFAULT_STALE_IN_FLIGHT_AFTER,
                    DEFAULT_ENQUEUE_SWEEP_INTERVAL, DEFAULT_ENQUEUE_SWEEP_ENABLED, DEFAULT_ENQUEUE_SWEEP_BATCH_SIZE);
        }

        public EcrConnectorMode effectiveMode() {
            if (mode == EcrConnectorMode.FAKE) {
                return EcrConnectorMode.FAKE;
            }
            if (mode == EcrConnectorMode.LIVE || enabled) {
                return EcrConnectorMode.LIVE;
            }
            return EcrConnectorMode.DISABLED;
        }

        @AssertTrue(message = "ECR durations (connectTimeout, readTimeout, pollInterval, staleInFlightAfter, retryDelays) must be positive")
        public boolean isDurationsPositive() {
            return isPositive(connectTimeout)
                    && isPositive(readTimeout)
                    && isPositive(pollInterval)
                    && isPositive(staleInFlightAfter)
                    && retryDelays.stream().allMatch(IntegrationProperties::isPositive);
        }

        @AssertTrue(message = "ECR batchSize must be between 1 and 200")
        public boolean isBatchSizeValid() {
            return batchSize >= 1 && batchSize <= 200;
        }

        @AssertTrue(message = "ECR enqueueSweepInterval must be positive")
        public boolean isEnqueueSweepIntervalPositive() {
            return isPositive(enqueueSweepInterval);
        }

        @AssertTrue(message = "ECR enqueueSweepBatchSize must be between 1 and 150")
        public boolean isEnqueueSweepBatchSizeValid() {
            return enqueueSweepBatchSize >= 1 && enqueueSweepBatchSize <= MAX_ENQUEUE_SWEEP_BATCH_SIZE;
        }

        @AssertTrue(message = "ECR baseUrl must be a valid http(s) URL when provided")
        public boolean isBaseUrlValidWhenPresent() {
            if (baseUrl == null || baseUrl.isBlank()) {
                return true;
            }
            return baseUrl.startsWith("http://") || baseUrl.startsWith("https://");
        }

        @AssertTrue(message = "ECR dispatch rate (batchSize * 60 / pollIntervalSeconds) must not exceed 50 calls/min")
        public boolean isDispatchRateWithinEcrThrottle() {
            if (pollInterval == null || pollInterval.isZero() || pollInterval.isNegative()) {
                return true; // Caught by isDurationsPositive
            }
            double pollSeconds = pollInterval.toMillis() / 1000.0;
            double callsPerMinute = (batchSize * 60.0) / pollSeconds;
            return callsPerMinute <= MAX_DISPATCH_RATE_PER_MINUTE;
        }

        @AssertTrue(message = "ECR staleInFlightAfter must be greater than batchSize * readTimeout + 10s safety margin")
        public boolean isStaleThresholdSafe() {
            if (readTimeout == null || staleInFlightAfter == null || batchSize < 1) {
                return true; // Caught by field/duration constraints
            }
            Duration minimumStale = readTimeout.multipliedBy(batchSize).plus(STALE_SAFETY_MARGIN);
            return staleInFlightAfter.compareTo(minimumStale) > 0;
        }
    }

    public record Toggle(boolean enabled) {
    }

    private static boolean isPositive(Duration d) {
        return d != null && !d.isZero() && !d.isNegative();
    }
}
