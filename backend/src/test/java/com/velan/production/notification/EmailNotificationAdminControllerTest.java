package com.velan.production.notification;

import com.velan.production.notification.api.MailGatewayPort;
import com.velan.production.notification.internal.api.EmailNotificationAdminController;
import com.velan.production.notification.internal.application.EmailNotificationAdminService;
import com.velan.production.shared.error.GlobalExceptionHandler;
import com.velan.production.shared.idempotency.IdempotencyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Method;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class EmailNotificationAdminControllerTest {

    private EmailNotificationAdminService adminService;
    private IdempotencyService idempotencyService;
    private MockMvc mockMvc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        adminService = mock(EmailNotificationAdminService.class);
        idempotencyService = mock(IdempotencyService.class);
        ObjectProvider<IdempotencyService> idemProvider = mock(ObjectProvider.class);
        when(idemProvider.getIfAvailable()).thenReturn(idempotencyService);
        ObjectProvider<tools.jackson.databind.ObjectMapper> mapperProvider = mock(ObjectProvider.class);
        when(mapperProvider.getIfAvailable(any())).thenReturn(new tools.jackson.databind.ObjectMapper());

        EmailNotificationAdminController controller = new EmailNotificationAdminController(
                adminService, idemProvider, mapperProvider);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void allAdminEndpointsRequireNotificationSettingsManagePermission() {
        for (Method m : EmailNotificationAdminController.class.getDeclaredMethods()) {
            if (java.lang.reflect.Modifier.isPublic(m.getModifiers())) {
                PreAuthorize pre = m.getAnnotation(PreAuthorize.class);
                assertThat(pre).as("Method %s must have @PreAuthorize", m.getName()).isNotNull();
                assertThat(pre.value()).contains("NOTIFICATION_SETTINGS_MANAGE");
            }
        }
    }

    @Test
    void missingIdempotencyKeyReturns400() throws Exception {
        mockMvc.perform(post("/api/v1/admin/notifications/email/test"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void replayedIdempotencyKeyDoesNotReexecuteService() throws Exception {
        when(idempotencyService.begin(anyString(), anyString()))
                .thenReturn(Optional.of("{\"outcome\":\"SENT\",\"errorMessage\":null}"));

        mockMvc.perform(post("/api/v1/admin/notifications/email/test")
                        .header("Idempotency-Key", "key-123")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk());

        verify(adminService, never()).sendTestEmail(any());
    }
}
