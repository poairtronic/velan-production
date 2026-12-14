package com.velan.production.notification.internal.infrastructure;

import com.velan.production.notification.api.EmailMode;
import com.velan.production.notification.api.EmailProperties;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

@Component
public class EmailModeStartupValidator {

    private final EmailProperties emailProperties;
    private final Environment environment;
    private final String smtpHost;

    public EmailModeStartupValidator(
            EmailProperties emailProperties,
            Environment environment,
            @Value("${spring.mail.host:}") String smtpHost) {
        this.emailProperties = emailProperties != null ? emailProperties : EmailProperties.defaults();
        this.environment = environment;
        this.smtpHost = smtpHost;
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
    }
}
