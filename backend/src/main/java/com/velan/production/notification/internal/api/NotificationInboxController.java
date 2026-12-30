package com.velan.production.notification.internal.api;

import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.api.NotificationRepositoryPort;
import com.velan.production.notification.internal.application.NotificationInboxService;
import com.velan.production.notification.internal.application.NotificationPolicyService;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationInboxController {

    private final NotificationInboxService inboxService;
    private final NotificationPolicyService policyService;

    public NotificationInboxController(NotificationInboxService inboxService) {
        this(inboxService, (NotificationPolicyService) null);
    }

    public NotificationInboxController(
            NotificationInboxService inboxService,
            NotificationPolicyService policyService) {
        this.inboxService = inboxService;
        this.policyService = policyService;
    }

    @Autowired
    public NotificationInboxController(
            NotificationInboxService inboxService,
            ObjectProvider<NotificationPolicyService> policyServiceProvider) {
        this(inboxService, policyServiceProvider != null ? policyServiceProvider.getIfAvailable() : null);
    }

    @GetMapping("/my-settings")
    public List<NotificationPolicyService.MyAlertSettingView> mySettings(
            @AuthenticationPrincipal AuthenticatedUser user) {
        if (policyService == null) {
            return List.of();
        }
        return policyService.listEffectiveSettingsForUser(user.userId());
    }

    @GetMapping
    public NotificationRepositoryPort.InboxPage list(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) Boolean unreadOnly,
            @RequestParam(required = false) NotificationPriority priority,
            @RequestParam(required = false) NotificationEventType eventType) {
        return inboxService.list(user.userId(), page, size, unreadOnly, priority, eventType);
    }

    @GetMapping("/unread-count")
    public Map<String, Long> unreadCount(@AuthenticationPrincipal AuthenticatedUser user) {
        return Map.of("unreadCount", inboxService.unreadCount(user.userId()));
    }

    @PatchMapping("/{id}/read")
    public Map<String, Integer> markRead(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID id) {
        return Map.of("updated", inboxService.markRead(user.userId(), id));
    }

    @PostMapping("/read-batch")
    public Map<String, Integer> markReadBatch(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestBody List<UUID> notificationIds) {
        if (notificationIds != null && notificationIds.size() > 150) {
            throw new ValidationException("At most 150 notification IDs allowed");
        }
        return Map.of("updated", inboxService.markReadBatch(user.userId(), notificationIds));
    }

    @PostMapping("/dismiss-batch")
    public Map<String, Integer> dismissBatch(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestBody List<UUID> notificationIds) {
        if (notificationIds != null && notificationIds.size() > 150) {
            throw new ValidationException("At most 150 notification IDs allowed");
        }
        return Map.of("updated", inboxService.dismissBatch(user.userId(), notificationIds));
    }

    @PostMapping("/read-all")
    public Map<String, Integer> markAllRead(@AuthenticationPrincipal AuthenticatedUser user) {
        return Map.of("updated", inboxService.markAllRead(user.userId()));
    }

    @PatchMapping("/{id}/dismiss")
    public Map<String, Integer> dismiss(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID id) {
        return Map.of("updated", inboxService.dismiss(user.userId(), id));
    }
}
