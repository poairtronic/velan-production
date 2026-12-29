package com.velan.production.vendor.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.RmDcDto;
import com.velan.production.integration.api.RmDcLineDto;
import com.velan.production.integration.api.RmVendorDcReadPort;
import com.velan.production.integration.api.RmVendorDto;
import com.velan.production.vendor.api.RmReadDtos.EnrichedRmDcsResponse;
import com.velan.production.vendor.api.RmReadDtos.RmVendorsResponse;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class RmReadControllerTests {

    @Configuration
    @EnableMethodSecurity
    static class TestSecurityConfig {
        @Bean
        StubPort stubPort() {
            return new StubPort();
        }

        @Bean
        RmReadController rmReadController(RmVendorDcReadPort port) {
            return new RmReadController(port);
        }
    }

    static class StubPort implements RmVendorDcReadPort {
        final AtomicReference<IntegrationResult<List<RmVendorDto>>> vendors =
                new AtomicReference<>(IntegrationResult.available(List.of()));
        final AtomicReference<IntegrationResult<List<RmDcDto>>> dcs =
                new AtomicReference<>(IntegrationResult.available(List.of()));

        @Override
        public IntegrationResult<List<RmVendorDto>> fetchVendors() {
            return vendors.get();
        }

        @Override
        public IntegrationResult<List<RmDcDto>> fetchType1Dcs() {
            return dcs.get();
        }
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    private static void loginAs(String role) {
        var auth = new UsernamePasswordAuthenticationToken(
                "user-" + role,
                "n/a",
                List.of(new SimpleGrantedAuthority("ROLE_" + role)));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @Test
    void vendorsRoleMatrixAllowsAdminAndPmOnly() {
        try (var ctx = new AnnotationConfigApplicationContext(TestSecurityConfig.class)) {
            RmReadController ctrl = ctx.getBean(RmReadController.class);
            StubPort port = ctx.getBean(StubPort.class);
            port.vendors.set(IntegrationResult.available(List.of(
                    new RmVendorDto("v-1", "VND-001", "A PONIBASS & CO", true),
                    new RmVendorDto("v-53", "VND-053", "FLAMETECH (MADRAS) PVT.LTD", true))));

            loginAs("ADMIN");
            assertThat(ctrl.listVendors(null, null).totalCount()).isEqualTo(2);

            loginAs("PM");
            assertThat(ctrl.listVendors("flame", true).items()).hasSize(1);

            for (String denied : List.of("QC", "OPERATOR", "DESIGNER", "MANAGEMENT")) {
                loginAs(denied);
                assertThatThrownBy(() -> ctrl.listVendors(null, null))
                        .as("Role %s must be denied /api/v1/rm/vendors", denied)
                        .isInstanceOf(AccessDeniedException.class);
            }
        }
    }

    @Test
    void dcsRoleMatrixAllowsAdminPmQcOnly() {
        try (var ctx = new AnnotationConfigApplicationContext(TestSecurityConfig.class)) {
            RmReadController ctrl = ctx.getBean(RmReadController.class);
            StubPort port = ctx.getBean(StubPort.class);
            port.dcs.set(IntegrationResult.available(List.of(
                    new RmDcDto(
                            "dc-1",
                            "SDC/2627/0001",
                            "PRODUCTION_PROCESS_OUTWARD",
                            Instant.parse("2026-11-07T10:00:00Z"),
                            "PARTIALLY_RETURNED",
                            "v-53",
                            "FLAMETECH (MADRAS) PVT.LTD",
                            "Heat Treatment",
                            List.of(new RmDcLineDto("l-1", "sc-1", "2397", "ARG DIA 34.975", 5, 0, 5, 3, 1))))));

            for (String allowed : List.of("ADMIN", "PM", "QC")) {
                loginAs(allowed);
                EnrichedRmDcsResponse res = ctrl.listType1Dcs(null, null);
                assertThat(res.available()).isTrue();
                assertThat(res.totalCount()).isEqualTo(1);
                assertThat(res.items().getFirst().items().getFirst().actualReceivedQty()).isEqualTo(5);
                assertThat(res.items().getFirst().items().getFirst().qcPassedQty()).isEqualTo(3);
                assertThat(res.items().getFirst().items().getFirst().qcRejectedQty()).isEqualTo(1);
            }

            for (String denied : List.of("OPERATOR", "DESIGNER", "MANAGEMENT")) {
                loginAs(denied);
                assertThatThrownBy(() -> ctrl.listType1Dcs(null, null))
                        .as("Role %s must be denied /api/v1/rm/dcs", denied)
                        .isInstanceOf(AccessDeniedException.class);
            }
        }
    }

    @Test
    void disabledAndFailureStatesReturnClearSafeMessages() {
        try (var ctx = new AnnotationConfigApplicationContext(TestSecurityConfig.class)) {
            RmReadController ctrl = ctx.getBean(RmReadController.class);
            StubPort port = ctx.getBean(StubPort.class);
            loginAs("ADMIN");

            port.vendors.set(IntegrationResult.disabled());
            RmVendorsResponse disabled = ctrl.listVendors(null, null);
            assertThat(disabled.available()).isFalse();
            assertThat(disabled.state()).isEqualTo("DISABLED");
            assertThat(disabled.message()).containsIgnoringCase("disabled");

            port.dcs.set(IntegrationResult.failed("RM returned HTTP 404 for GET /api/integration/dcs"));
            EnrichedRmDcsResponse r404 = ctrl.listType1Dcs(null, null);
            assertThat(r404.available()).isFalse();
            assertThat(r404.message()).contains("404");

            port.dcs.set(IntegrationResult.failed("RM returned HTTP 401 for GET /api/integration/dcs"));
            EnrichedRmDcsResponse r401 = ctrl.listType1Dcs(null, null);
            assertThat(r401.available()).isFalse();
            assertThat(r401.message()).contains("401");

            port.dcs.set(IntegrationResult.failed("RM GET /api/integration/dcs failed: Read timed out"));
            EnrichedRmDcsResponse rTimeout = ctrl.listType1Dcs(null, null);
            assertThat(rTimeout.available()).isFalse();
            assertThat(rTimeout.message()).containsIgnoringCase("timed out");
        }
    }
}
