package com.velan.production.integration.internal.infrastructure;

import com.velan.production.VelanProductionApplication;
import com.velan.production.integration.api.EcrAck;
import com.velan.production.integration.api.EcrExceptionPayload;
import com.velan.production.integration.api.EcrGateway;
import com.velan.production.integration.api.EcrSendResult;
import com.velan.production.integration.api.domain.EcrConnectorMode;
import com.velan.production.integration.api.domain.EcrSendOutcome;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ConfigurableApplicationContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EcrConnectorConfigAndFakeTests {

    @Test
    void fakeModeWiresFakeGatewaySupportsIdempotencyAndSimulatesFailures() {
        var fakeProps = new IntegrationProperties(
                IntegrationProperties.RmProperties.disabledDefaults(),
                new IntegrationProperties.EcrProperties(
                        true, EcrConnectorMode.FAKE, null, null,
                        Duration.ofSeconds(5), Duration.ofSeconds(20), Duration.ofSeconds(10),
                        IntegrationProperties.EcrProperties.DEFAULT_RETRY_DELAYS, 20, Duration.ofMinutes(2)));

        new ApplicationContextRunner()
                .withUserConfiguration(IntegrationConfig.class)
                .withBean(IntegrationProperties.class, () -> fakeProps)
                .run(context -> {
                    assertNull(context.getStartupFailure());
                    EcrGateway gateway = context.getBean(EcrGateway.class);
                    FakeEcrGateway fake = assertInstanceOf(FakeEcrGateway.class, gateway);

                    UUID key1 = UUID.randomUUID();
                    UUID key2 = UUID.randomUUID();
                    var payload = samplePayload(key1);

                    // Idempotent repeat for same key returns exact same reportNumber & reportId
                    EcrSendResult first = fake.dispatch(payload, key1);
                    EcrSendResult repeat = fake.dispatch(payload, key1);
                    assertEquals(EcrSendOutcome.SENT, first.outcome());
                    assertEquals(first.ack(), repeat.ack());
                    assertTrue(first.ack().ecrReference().startsWith("AGIPL-2026-ERR-9"));

                    // Different key gets next sequence number
                    EcrSendResult second = fake.dispatch(payload, key2);
                    assertEquals(EcrSendOutcome.SENT, second.outcome());
                    assertEquals("AGIPL-2026-ERR-90002", second.ack().ecrReference());

                    // Failure simulation hooks
                    fake.enqueueSimulatedResult(EcrSendResult.retryableFailure(503, "ECR 503"));
                    assertEquals(EcrSendOutcome.RETRYABLE_FAILURE, fake.dispatch(payload, UUID.randomUUID()).outcome());

                    fake.enqueueSimulatedResult(EcrSendResult.fatal(400, "ECR 400"));
                    EcrSendResult fatal = fake.dispatch(payload, UUID.randomUUID());
                    assertEquals(EcrSendOutcome.FATAL, fatal.outcome());
                    assertEquals(400, fatal.httpStatus());

                    fake.enqueueSimulatedResult(EcrSendResult.ambiguousTimeout(504, "ECR 504 timeout"));
                    assertEquals(EcrSendOutcome.AMBIGUOUS_TIMEOUT, fake.dispatch(payload, UUID.randomUUID()).outcome());
                });
    }

    @Test
    void fakeModeIsRefusedInProdProfile() {
        var fakeProps = new IntegrationProperties(
                IntegrationProperties.RmProperties.disabledDefaults(),
                new IntegrationProperties.EcrProperties(
                        true, EcrConnectorMode.FAKE, null, null,
                        Duration.ofSeconds(5), Duration.ofSeconds(20), Duration.ofSeconds(10),
                        IntegrationProperties.EcrProperties.DEFAULT_RETRY_DELAYS, 20, Duration.ofMinutes(2)));

        new ApplicationContextRunner()
                .withPropertyValues("spring.profiles.active=prod")
                .withUserConfiguration(IntegrationConfig.class)
                .withBean(IntegrationProperties.class, () -> fakeProps)
                .run(context -> {
                    Throwable ex = context.getStartupFailure();
                    assertNotNull(ex);
                    assertTrue(rootCauseMessage(ex).contains("ECR integration FAKE mode is forbidden in the prod profile"));
                });
    }

    @Test
    void propertiesValidationRejectsInvalidEcrConfigAtStartup() {
        assertThrows(Exception.class, () -> {
            try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(VelanProductionApplication.class)
                    .profiles("test")
                    .properties("server.port=0")
                    .run("--app.integration.ecr.read-timeout=PT0S")) {
                assertNotNull(ctx);
            }
        });

        assertThrows(Exception.class, () -> {
            try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(VelanProductionApplication.class)
                    .profiles("test")
                    .properties("server.port=0")
                    .run("--app.integration.ecr.batch-size=0")) {
                assertNotNull(ctx);
            }
        });

        assertThrows(Exception.class, () -> {
            try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(VelanProductionApplication.class)
                    .profiles("test")
                    .properties("server.port=0")
                    .run("--app.integration.ecr.base-url=ftp://invalid")) {
                assertNotNull(ctx);
            }
        });

        // Dispatch rate > 50 calls/min refused (batch-size=10, poll-interval=PT10S => 60/min)
        assertThrows(Exception.class, () -> {
            try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(VelanProductionApplication.class)
                    .profiles("test")
                    .properties("server.port=0")
                    .run("--app.integration.ecr.batch-size=10", "--app.integration.ecr.poll-interval=PT10S",
                            "--app.integration.ecr.stale-in-flight-after=PT5M")) {
                assertNotNull(ctx);
            }
        });

        // stale-in-flight-after <= batchSize * readTimeout + 10s refused (5 * 20s + 10s = 110s, PT90S fails)
        assertThrows(Exception.class, () -> {
            try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(VelanProductionApplication.class)
                    .profiles("test")
                    .properties("server.port=0")
                    .run("--app.integration.ecr.batch-size=5", "--app.integration.ecr.read-timeout=PT20S",
                            "--app.integration.ecr.stale-in-flight-after=PT90S")) {
                assertNotNull(ctx);
            }
        });
    }

    @Test
    void dtoInvariantsAndDefaultsAreEnforced() {
        EcrAck legacyAck = new EcrAck("AGIPL-2026-ERR-00001");
        assertEquals("AGIPL-2026-ERR-00001", legacyAck.ecrReference());
        assertNull(legacyAck.reportId());

        assertThrows(IllegalArgumentException.class, () -> new EcrExceptionPayload(
                UUID.randomUUID(), "SC-1", "PO-1", "Flange", "SN-1", "Op 10",
                "QC_FAIL", "REJECT_AND_RESTART", "Reason", 0, "PM", null, null, null, null));

        var defaults = IntegrationProperties.EcrProperties.disabledDefaults();
        assertEquals(Duration.ofSeconds(20), defaults.readTimeout());
        assertEquals(Duration.ofMinutes(2), defaults.staleInFlightAfter());
        assertEquals(List.of(
                Duration.ofSeconds(10),
                Duration.ofSeconds(30),
                Duration.ofMinutes(2),
                Duration.ofMinutes(5)), defaults.retryDelays());
    }

    private static EcrExceptionPayload samplePayload(UUID productionRef) {
        return new EcrExceptionPayload(
                productionRef, "SC-100", "PO-100", "Flange", "SN-01", "Op 10",
                "QC_FAIL", "REJECT_AND_RESTART", "Out of tolerance",
                1, "Alice (PM)", null, null, null, null);
    }

    private static String rootCauseMessage(Throwable t) {
        Throwable cur = t;
        while (cur.getCause() != null) {
            cur = cur.getCause();
        }
        return cur.getMessage() == null ? "" : cur.getMessage();
    }
}
