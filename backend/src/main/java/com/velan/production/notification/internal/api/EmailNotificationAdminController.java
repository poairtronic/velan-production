package com.velan.production.notification.internal.api;

import com.velan.production.notification.api.EmailProperties;
import com.velan.production.notification.api.MailGatewayPort;
import com.velan.production.notification.api.domain.EmailMode;
import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.internal.application.EmailNotificationAdminService;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Tag(name = "Notifications - Email Admin", description = "Admin email notification toggles, outbox queue, retry, and test dispatch")
@RestController
@RequestMapping("/api/v1/admin/notifications/email")
public class EmailNotificationAdminController {

    private final EmailNotificationAdminService adminService;
    private final IdempotencyService idempotencyService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate txTemplate;
    private final EmailProperties emailProperties;

    public EmailNotificationAdminController(
            EmailNotificationAdminService adminService,
            ObjectProvider<IdempotencyService> idempotencyServiceProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<PlatformTransactionManager> txManagerProvider) {
        this(adminService, idempotencyServiceProvider, objectMapperProvider, txManagerProvider, null);
    }

    @Autowired
    public EmailNotificationAdminController(
            EmailNotificationAdminService adminService,
            ObjectProvider<IdempotencyService> idempotencyServiceProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<PlatformTransactionManager> txManagerProvider,
            ObjectProvider<EmailProperties> emailPropertiesProvider) {
        this.adminService = adminService;
        this.idempotencyService = idempotencyServiceProvider != null ? idempotencyServiceProvider.getIfAvailable() : null;
        this.objectMapper = objectMapperProvider != null ? objectMapperProvider.getIfAvailable(ObjectMapper::new) : new ObjectMapper();
        PlatformTransactionManager txManager = txManagerProvider != null ? txManagerProvider.getIfAvailable() : null;
        this.txTemplate = txManager != null ? new TransactionTemplate(txManager) : null;
        this.emailProperties = emailPropertiesProvider != null
                ? emailPropertiesProvider.getIfAvailable(EmailProperties::defaults)
                : EmailProperties.defaults();
    }

    @Operation(summary = "Get current live email delivery configuration status")
    @GetMapping("/status")
    @PreAuthorize("@permissions.has('NOTIFICATION_SETTINGS_MANAGE')")
    public EmailStatusView getStatus() {
        return new EmailStatusView(
                emailProperties.mode(),
                emailProperties.from() != null && !emailProperties.from().isBlank(),
                emailProperties.batchSize(),
                emailProperties.retentionDays());
    }

    @Operation(summary = "List email on/off toggles per notification event type")
    @GetMapping("/settings")
    @PreAuthorize("@permissions.has('NOTIFICATION_SETTINGS_MANAGE')")
    public List<EmailNotificationAdminService.EmailEventSettingView> listSettings() {
        return adminService.listSettings();
    }

    @Operation(summary = "Enable or disable email notifications for an event type")
    @PutMapping("/settings/{eventType}")
    @PreAuthorize("@permissions.has('NOTIFICATION_SETTINGS_MANAGE')")
    public void updateSetting(
            @PathVariable NotificationEventType eventType,
            @RequestBody UpdateEmailSettingRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (request == null) {
            throw new ValidationException("Request body is required");
        }
        adminService.updateSetting(eventType, request.enabled(), actor != null ? actor.userId() : null);
    }

    @Operation(summary = "List paged email outbox rows without bodies")
    @GetMapping("/outbox")
    @PreAuthorize("@permissions.has('NOTIFICATION_SETTINGS_MANAGE')")
    public PageQuery.PageResult<EmailNotificationAdminService.EmailOutboxSummaryView> listOutbox(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String status) {
        return adminService.listOutbox(page, size, status);
    }

    @Operation(summary = "Manually retry a DEAD_LETTER or AMBIGUOUS email outbox row")
    @PostMapping("/outbox/{id}/retry")
    @PreAuthorize("@permissions.has('NOTIFICATION_SETTINGS_MANAGE')")
    public void retryOutbox(
            @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) RetryEmailRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        requireIdempotencyKey(idempotencyKey);
        String reason = request != null ? request.reason() : null;
        Boolean confirmAmbiguous = request != null ? request.confirmAmbiguous() : null;
        if (idempotencyService != null) {
            String hash = sha256("retry:" + id + ":" + reason + ":" + confirmAmbiguous);
            UUID actorId = actor != null ? actor.userId() : null;
            runInTx(() -> {
                Optional<String> replay = idempotencyService.begin(idempotencyKey, hash);
                if (replay.isPresent()) {
                    return null;
                }
                adminService.retryOutbox(id, reason, confirmAmbiguous, actorId);
                idempotencyService.complete(idempotencyKey, "{}");
                return null;
            });
            return;
        }
        adminService.retryOutbox(id, reason, confirmAmbiguous, actor != null ? actor.userId() : null);
    }

    @Operation(summary = "Send a test email to the current Admin user's own email address")
    @PostMapping("/test")
    @PreAuthorize("@permissions.has('NOTIFICATION_SETTINGS_MANAGE')")
    public MailGatewayPort.MailSendResult sendTestEmail(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        requireIdempotencyKey(idempotencyKey);
        UUID actorId = actor != null ? actor.userId() : null;
        if (idempotencyService != null) {
            String hash = sha256("test:" + actorId);
            return runInTx(() -> {
                Optional<String> replay = idempotencyService.begin(idempotencyKey, hash);
                if (replay.isPresent()) {
                    try {
                        return objectMapper.readValue(replay.get(), MailGatewayPort.MailSendResult.class);
                    } catch (Exception ignored) {
                        return MailGatewayPort.MailSendResult.sent();
                    }
                }
                MailGatewayPort.MailSendResult result = adminService.sendTestEmail(actorId);
                try {
                    idempotencyService.complete(idempotencyKey, objectMapper.writeValueAsString(result));
                } catch (Exception ignored) {
                    idempotencyService.complete(idempotencyKey, "{}");
                }
                return result;
            });
        }
        return adminService.sendTestEmail(actorId);
    }

    private <T> T runInTx(java.util.function.Supplier<T> action) {
        if (txTemplate != null) {
            return txTemplate.execute(status -> action.get());
        }
        return action.get();
    }

    private static void requireIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new ValidationException("Idempotency-Key header is required");
        }
    }

    private static String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    public record UpdateEmailSettingRequest(boolean enabled) {
    }

    public record RetryEmailRequest(String reason, Boolean confirmAmbiguous) {
    }

    public record EmailStatusView(
            EmailMode mode,
            boolean fromConfigured,
            int batchSize,
            int retentionDays
    ) {
    }
}
