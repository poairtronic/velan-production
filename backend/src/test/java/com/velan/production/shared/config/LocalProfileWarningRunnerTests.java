package com.velan.production.shared.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(OutputCaptureExtension.class)
class LocalProfileWarningRunnerTests {

    @Test
    void logsWarnBannerWhenLocalProfileActive(CapturedOutput output) {
        MockEnvironment env = new MockEnvironment().withProperty("spring.profiles.active", "local");
        env.setActiveProfiles("local");

        new LocalProfileWarningRunner(env).warnIfNoDatabaseProfile();

        assertTrue(output.getOut().contains("WARN"));
        assertTrue(output.getOut().contains("NO DATABASE - login and all data endpoints will fail. Use local-db."));
    }

    @Test
    void logsWarnBannerOnApplicationReadyEventWhenLocalProfileActive(CapturedOutput output) {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            ctx.getEnvironment().setActiveProfiles("local");
            ctx.register(LocalProfileWarningRunner.class);
            ctx.refresh();
            ctx.publishEvent(new ApplicationReadyEvent(new SpringApplication(LocalProfileWarningRunner.class), new String[0], ctx, null));
        }

        assertTrue(output.getOut().contains("NO DATABASE - login and all data endpoints will fail. Use local-db."));
    }

    @Test
    void doesNotLogWarnBannerWhenLocalDbProfileActive(CapturedOutput output) {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("local-db");

        new LocalProfileWarningRunner(env).warnIfNoDatabaseProfile();

        assertFalse(output.getOut().contains("NO DATABASE - login and all data endpoints will fail. Use local-db."));
    }
}
