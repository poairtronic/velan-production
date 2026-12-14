package com.velan.production.notification.internal.api;

import com.velan.production.notification.api.MailGatewayPort;
import com.velan.production.notification.api.NotificationEventType;
import com.velan.production.notification.internal.application.EmailNotificationAdminService;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@Tag(name = "Notifications - Email Admin", description = "Admin email notification toggles, outbox queue, retry, and test dispatch")
@RestController
@RequestMapping("/api/v1/admin/notifications/email")
public class EmailNotificationAdminController {

    private final EmailNotificationAdminService adminService;

    public EmailNotificationAdminController(EmailNotificationAdminService adminService) {
        this.adminService = adminService;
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
        adminService.retryOutbox(id, reason, confirmAmbiguous, actor != null ? actor.userId() : null);
    }

    @Operation(summary = "Send a test email to the current Admin user's own email address")
    @PostMapping("/test")
    @PreAuthorize("@permissions.has('NOTIFICATION_SETTINGS_MANAGE')")
    public MailGatewayPort.MailSendResult sendTestEmail(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        requireIdempotencyKey(idempotencyKey);
        return adminService.sendTestEmail(actor != null ? actor.userId() : null);
    }

    private static void requireIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new ValidationException("Idempotency-Key header is required");
        }
    }

    public record UpdateEmailSettingRequest(boolean enabled) {
    }

    public record RetryEmailRequest(String reason, Boolean confirmAmbiguous) {
    }
}
