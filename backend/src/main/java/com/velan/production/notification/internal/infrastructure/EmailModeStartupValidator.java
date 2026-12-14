package com.velan.production.notification.internal.infrastructure;

import com.velan.production.notification.api.domain.EmailMode;
import com.velan.production.notification.api.EmailProperties;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
public class EmailModeStartupValidator {

    private final EmailProperties emailProperties;
    private final Environment environment;
    private final String smtpHost;
    private final long connectionTimeoutMs;
    private final long timeoutMs;
    private final long writeTimeoutMs;

    public EmailModeStartupValidator(
            EmailProperties emailProperties,
            Environment environment,
            @Value("${spring.mail.host:}") String smtpHost,
            @Value("${spring.mail.properties.mail.smtp.connectiontimeout:5000}") long connectionTimeoutMs,
            @Value("${spring.mail.properties.mail.smtp.timeout:10000}") long timeoutMs,
            @Value("${spring.mail.properties.mail.smtp.writetimeout:10000}") long writeTimeoutMs) {
        this.emailProperties = emailProperties != null ? emailProperties : EmailProperties.defaults();
        this.environment = environment;
        this.smtpHost = smtpHost;
        this.connectionTimeoutMs = connectionTimeoutMs;
        this.timeoutMs = timeoutMs;
        this.writeTimeoutMs = writeTimeoutMs;
    }

    @PostConstruct
    public void validate() {
        EmailMode mode = emailProperties.mode();
        if (mode == EmailMode.FAKE && environment != null && environment.acceptsProfiles(Profiles.of("prod"))) {
            throw new IllegalStateException("app.notifications.email.mode=FAKE is not allowed in prod profile");
        }
        if (mode == EmailMode.LIVE) {
            if (smtpHost == null || smtpHost.isBlank()) {
                throw new IllegalStateException("spring.mail.host must be configured when email mode is LIVE");
            }
            if (emailProperties.from() == null || emailProperties.from().isBlank()) {
                throw new IllegalStateException("app.notifications.email.from must be configured when email mode is LIVE");
            }
        }
        Duration totalSmtpTimeout = Duration.ofMillis(Math.max(0, connectionTimeoutMs) + Math.max(0, timeoutMs) + Math.max(0, writeTimeoutMs));
        Duration maxBatchDuration = totalSmtpTimeout.multipliedBy(emailProperties.batchSize());
        if (maxBatchDuration.compareTo(emailProperties.staleInFlightAfter()) >= 0) {
            throw new IllegalStateException(
                    "batchSize * totalSmtpTimeout (" + maxBatchDuration + ") must be less than staleInFlightAfter ("
                            + emailProperties.staleInFlightAfter() + ")");
        }
    }
}
