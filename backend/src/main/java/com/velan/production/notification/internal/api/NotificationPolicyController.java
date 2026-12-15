package com.velan.production.notification.internal.api;

import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.internal.application.NotificationPolicyService;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("@permissions.has('NOTIFICATION_SETTINGS_MANAGE')")
public class NotificationPolicyController {

    private final NotificationPolicyService policyService;

    public NotificationPolicyController(NotificationPolicyService policyService) {
        this.policyService = policyService;
    }

    @GetMapping("/notification-policy")
    public List<NotificationPolicyService.PolicyRuleView> listRules() {
        return policyService.listRules();
    }

    @PutMapping("/notification-policy")
    public void updateRule(
            @AuthenticationPrincipal AuthenticatedUser actor,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody UpdateRuleRequest request) {
        requireIdempotencyKey(idempotencyKey);
        policyService.updateRule(
                request.eventType(),
                request.roleCode(),
                request.enabled(),
                request.priority(),
                actor.userId());
    }

    @PutMapping("/users/{userId}/notification-overrides")
    public void setOverride(
            @AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID userId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody SetOverrideRequest request) {
        requireIdempotencyKey(idempotencyKey);
        policyService.setUserOverride(userId, request.eventType(), request.enabled(), actor.userId());
    }

    @DeleteMapping("/users/{userId}/notification-overrides/{eventType}")
    public void clearOverride(
            @AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID userId,
            @PathVariable NotificationEventType eventType,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        requireIdempotencyKey(idempotencyKey);
        policyService.clearUserOverride(userId, eventType, actor.userId());
    }

    private static void requireIdempotencyKey(String key) {
        if (key == null || key.isBlank()) {
            throw new ValidationException("Idempotency-Key header is required");
        }
    }

    public record UpdateRuleRequest(
            NotificationEventType eventType,
            String roleCode,
            boolean enabled,
            NotificationPriority priority
    ) {
    }

    public record SetOverrideRequest(
            NotificationEventType eventType,
            boolean enabled
    ) {
    }
}
