package com.velan.production.order.api;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

import com.velan.production.order.internal.application.SizeCardProductService;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.ResponseStatus;

class DesignConfirmSecurityTests {

    @Configuration
    @EnableMethodSecurity
    static class TestSecurityConfig {

        @Bean
        SizeCardProductService sizeCardProductService() {
            return mock(SizeCardProductService.class);
        }

        @Bean
        SizeCardProductController sizeCardProductController(SizeCardProductService service) {
            return new SizeCardProductController(service);
        }

        @Bean(name = "permissions")
        TestPermissionChecker permissions() {
            return new TestPermissionChecker();
        }
    }

    static class TestPermissionChecker {
        @SuppressWarnings("unchecked")
        public boolean has(String permission) {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth == null || !(auth.getCredentials() instanceof Set<?> perms)) {
                return false;
            }
            return ((Set<String>) perms).contains(permission);
        }
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void confirmAndReopenRequireFlowSelectAndAdminOverrideRespectively() throws NoSuchMethodException {
        Method confirm = SizeCardProductController.class.getMethod("confirmDesign", UUID.class, UUID.class);
        Method reopen = SizeCardProductController.class.getMethod("reopenDesign", UUID.class, UUID.class);

        assertEquals("@permissions.has('FLOW_SELECT')", confirm.getAnnotation(PreAuthorize.class).value());
        assertEquals("@permissions.has('RECORD_CANCEL_DELETE')", reopen.getAnnotation(PreAuthorize.class).value());
        assertEquals(HttpStatus.NO_CONTENT, confirm.getAnnotation(ResponseStatus.class).value());
        assertEquals(HttpStatus.NO_CONTENT, reopen.getAnnotation(ResponseStatus.class).value());
    }

    @Test
    void confirmAllowedForDesignerPmAndReopenAllowedForAdminOnly() {
        try (var ctx = new AnnotationConfigApplicationContext(TestSecurityConfig.class)) {
            SizeCardProductController controller = ctx.getBean(SizeCardProductController.class);
            UUID scId = UUID.randomUUID();
            UUID scProductId = UUID.randomUUID();

            // QC, OPERATOR, MANAGEMENT lack both -> 403 on confirm and reopen
            for (String role : List.of("QC", "OPERATOR", "MANAGEMENT")) {
                setAuth(role, Set.of("MASTER_DATA_VIEW", "SC_STATUS_VIEW"));
                assertThrows(AccessDeniedException.class, () -> controller.confirmDesign(scId, scProductId),
                        role + " must get 403 on confirm");
                assertThrows(AccessDeniedException.class, () -> controller.reopenDesign(scId, scProductId),
                        role + " must get 403 on reopen");
            }

            // DESIGNER, PM have FLOW_SELECT only -> allowed on confirm, 403 on reopen
            for (String role : List.of("DESIGNER", "PM")) {
                setAuth(role, Set.of("FLOW_SELECT"));
                assertDoesNotThrow(() -> controller.confirmDesign(scId, scProductId),
                        role + " must be allowed on confirm");
                assertThrows(AccessDeniedException.class, () -> controller.reopenDesign(scId, scProductId),
                        role + " must get 403 on reopen");
            }

            // ADMIN has RECORD_CANCEL_DELETE -> allowed on reopen
            setAuth("ADMIN", Set.of("FLOW_SELECT", "RECORD_CANCEL_DELETE"));
            assertDoesNotThrow(() -> controller.reopenDesign(scId, scProductId),
                    "ADMIN must be allowed on reopen");
        }
    }

    private static void setAuth(String role, Set<String> permissions) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(role, permissions, List.of()));
    }
}
