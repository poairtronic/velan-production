package com.velan.production.integration.internal.infrastructure;

import com.velan.production.VelanProductionApplication;
import com.velan.production.integration.api.EcrReplacementIssueNotice;
import com.velan.production.integration.api.MaterialIssueGate;
import com.velan.production.integration.api.MaterialIssueNotice;
import com.velan.production.integration.api.RmSyncStatusSnapshot;
import com.velan.production.integration.api.SizeCardIntakeNotice;
import com.velan.production.integration.api.SizeCardIntakeSource;
import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.integration.api.VendorReturnSource;
import com.velan.production.integration.api.domain.EcrReplacementIssueStatus;
import com.velan.production.integration.api.domain.RmConnectorMode;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ConfigurableApplicationContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RmConnectorConfigAndFakeTests {

    @Test
    void fakeModeWiresFakeBeansAndCoversAllThreeDcReturnStatuses() {
        var fakeProps = new IntegrationProperties(
                new IntegrationProperties.RmProperties(
                        true, RmConnectorMode.FAKE, null, null, null,
                        Duration.ofMinutes(5), Duration.ofSeconds(5), Duration.ofSeconds(15),
                        3, Duration.ofSeconds(2), 90),
                new IntegrationProperties.Toggle(false));

        new ApplicationContextRunner()
                .withUserConfiguration(IntegrationConfig.class)
                .withBean(IntegrationProperties.class, () -> fakeProps)
                .run(context -> {
                    assertNullFailure(context.getStartupFailure());
                    SizeCardIntakeSource scSource = context.getBean(SizeCardIntakeSource.class);
                    MaterialIssueGate materialGate = context.getBean(MaterialIssueGate.class);
                    VendorReturnSource vendorSource = context.getBean(VendorReturnSource.class);

                    assertInstanceOf(FakeSizeCardIntakeSource.class, scSource);
                    assertInstanceOf(FakeMaterialIssueGate.class, materialGate);
                    assertInstanceOf(FakeVendorReturnSource.class, vendorSource);

                    var scRes = scSource.fetchSince(Instant.EPOCH);
                    assertTrue(scRes.isAvailable());
                    assertFalse(scRes.data().isEmpty());
                    assertEquals("CUST-VEL-01", scRes.data().getFirst().customerCode());

                    assertTrue(materialGate.isIssued("SC-2579", "Flange").data());
                    assertFalse(materialGate.isIssued("SC-2579", "Spindle").data());
                    assertTrue(materialGate.isReplacementMaterialIssued("ECR-2026-0001").data());
                    assertFalse(materialGate.isReplacementMaterialIssued("ECR-2026-0002").data());

                    var dcRes = vendorSource.fetchSince(Instant.EPOCH);
                    assertTrue(dcRes.isAvailable());
                    Set<VendorDcStatus> statuses = dcRes.data().stream()
                            .map(VendorReturnNotice::status)
                            .collect(Collectors.toSet());
                    assertEquals(Set.of(
                            VendorDcStatus.NOT_RECEIVED,
                            VendorDcStatus.PARTIAL,
                            VendorDcStatus.RECEIVED), statuses);
                });
    }

    @Test
    void fakeModeIsRefusedInProdProfile() {
        var fakeProps = new IntegrationProperties(
                new IntegrationProperties.RmProperties(
                        true, RmConnectorMode.FAKE, null, null, null,
                        Duration.ofMinutes(5), Duration.ofSeconds(5), Duration.ofSeconds(15),
                        3, Duration.ofSeconds(2), 90),
                new IntegrationProperties.Toggle(false));

        new ApplicationContextRunner()
                .withPropertyValues("spring.profiles.active=prod")
                .withUserConfiguration(IntegrationConfig.class)
                .withBean(IntegrationProperties.class, () -> fakeProps)
                .run(context -> {
                    Throwable ex = context.getStartupFailure();
                    assertNotNull(ex);
                    assertTrue(rootCauseMessage(ex).contains("RM integration FAKE mode is forbidden in the prod profile"));
                });
    }

    @Test
    void propertiesValidationRejectsInvalidRmConfigAtStartup() {
        assertThrows(Exception.class, () -> {
            try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(VelanProductionApplication.class)
                    .profiles("test")
                    .properties("server.port=0")
                    .run("--app.integration.rm.poll-interval=PT0S")) {
                assertNotNull(ctx);
            }
        });

        assertThrows(Exception.class, () -> {
            try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(VelanProductionApplication.class)
                    .profiles("test")
                    .properties("server.port=0")
                    .run("--app.integration.rm.retry-attempts=99")) {
                assertNotNull(ctx);
            }
        });

        assertThrows(Exception.class, () -> {
            try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(VelanProductionApplication.class)
                    .profiles("test")
                    .properties("server.port=0")
                    .run("--app.integration.rm.base-url=ftp://invalid")) {
                assertNotNull(ctx);
            }
        });
    }

    @Test
    void dtoInvariantsAreEnforced() {
        // Backward-compatible 3-arg SizeCardIntakeNotice
        var legacySc = new SizeCardIntakeNotice("PO-1", "SC-1",
                List.of(new SizeCardIntakeNotice.SizeCardIntakeItem("Flange", 2)));
        assertEquals("SC-1", legacySc.sizeCardNo());
        assertEquals("Flange", legacySc.items().getFirst().productName());

        // MaterialIssueNotice invariant: issued must match totalIssuedQty > 0
        assertThrows(IllegalArgumentException.class, () -> new MaterialIssueNotice(
                "rm-sc-1", "SC-1", "rm-1", "Flange",
                true, BigDecimal.ZERO, BigDecimal.TEN, null, null));

        // VendorReturnNotice invariant: status must match derived return status
        assertThrows(IllegalArgumentException.class, () -> new VendorReturnNotice(
                "DC-1", "SC-1", "Flange", "Vendor A", "Plating",
                10, 5, VendorDcStatus.RECEIVED));
        assertEquals(VendorDcStatus.NOT_RECEIVED, VendorReturnNotice.deriveReturnStatus(10, 0));
        assertEquals(VendorDcStatus.PARTIAL, VendorReturnNotice.deriveReturnStatus(10, 5));
        assertEquals(VendorDcStatus.RECEIVED, VendorReturnNotice.deriveReturnStatus(10, 10));

        // EcrReplacementIssueNotice & RmSyncStatusSnapshot
        var ecr = new EcrReplacementIssueNotice(
                "e1", "ECR-1", "SC-1", "Flange", 1, EcrReplacementIssueStatus.PENDING, null);
        assertEquals("ECR-1", ecr.reportNumber());
        assertThrows(IllegalArgumentException.class, () -> new EcrReplacementIssueNotice(
                "e1", "ECR-1", "SC-1", "Flange", 0, EcrReplacementIssueStatus.PENDING, null));

        var snapshot = new RmSyncStatusSnapshot(
                RmConnectorMode.DISABLED, false, Map.of(), null, null, null, null);
        assertEquals(RmConnectorMode.DISABLED, snapshot.mode());
    }

    private static void assertNullFailure(Throwable failure) {
        if (failure != null) {
            throw new AssertionError("Expected context to start without failure", failure);
        }
    }

    private static String rootCauseMessage(Throwable t) {
        Throwable cur = t;
        while (cur.getCause() != null) {
            cur = cur.getCause();
        }
        return cur.getMessage() == null ? "" : cur.getMessage();
    }
}
