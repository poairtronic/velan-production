package com.velan.production.shared.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Logs a loud warning banner at startup whenever the DB-free {@code local} profile is active.
 */
@Component
public class LocalProfileWarningRunner {

    static final String WARNING_BANNER =
            "NO DATABASE - login and all data endpoints will fail. Use local-db.";

    private static final Logger log = LoggerFactory.getLogger(LocalProfileWarningRunner.class);

    private final Environment environment;

    public LocalProfileWarningRunner(Environment environment) {
        this.environment = environment;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warnIfNoDatabaseProfile() {
        if (environment.acceptsProfiles(Profiles.of("local"))
                && !environment.acceptsProfiles(Profiles.of("local-db"))) {
            log.warn("\n================================================================================\n"
                    + "{}\n"
                    + "================================================================================",
                    WARNING_BANNER);
        }
    }
}
