package com.velan.production.notification.internal.api;

import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.internal.application.NotificationPolicyService;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("@permissions.has('NOTIFICATION_SETTINGS_MANAGE')")
public class NotificationPolicyController {

    private final NotificationPolicyService policyService;
    private final IdempotencyService idempotencyService;
    private final TransactionTemplate txTemplate;

    public NotificationPolicyController(NotificationPolicyService policyService) {
        this(policyService, (IdempotencyService) null, (PlatformTransactionManager) null);
    }

    public NotificationPolicyController(
            NotificationPolicyService policyService,
            IdempotencyService idempotencyService,
            PlatformTransactionManager txManager) {
        this.policyService = policyService;
        this.idempotencyService = idempotencyService;
        this.txTemplate = txManager != null ? new TransactionTemplate(txManager) : null;
    }

    @Autowired
    public NotificationPolicyController(
            NotificationPolicyService policyService,
            ObjectProvider<IdempotencyService> idempotencyServiceProvider,
            ObjectProvider<PlatformTransactionManager> txManagerProvider) {
        this(
                policyService,
                idempotencyServiceProvider != null ? idempotencyServiceProvider.getIfAvailable() : null,
                txManagerProvider != null ? txManagerProvider.getIfAvailable() : null);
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
        if (request == null) {
            throw new ValidationException("Request body is required");
        }
        UUID actorId = actor != null ? actor.userId() : null;
        String hash = sha256("updateRule:" + actorId + ":" + request.eventType() + ":"
                + request.roleCode() + ":" + request.enabled() + ":" + request.priority());
        executeIdempotent(idempotencyKey, hash, () -> policyService.updateRule(
                request.eventType(),
                request.roleCode(),
                request.enabled(),
                request.priority(),
                actorId));
    }

    @GetMapping("/users/{userId}/notification-overrides")
    public List<NotificationPolicyService.UserOverrideView> listUserOverrides(@PathVariable UUID userId) {
        return policyService.listUserOverrides(userId);
    }

    @PutMapping("/users/{userId}/notification-overrides")
    public void setOverride(
            @AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID userId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody SetOverrideRequest request) {
        requireIdempotencyKey(idempotencyKey);
        if (request == null) {
            throw new ValidationException("Request body is required");
        }
        UUID actorId = actor != null ? actor.userId() : null;
        String hash = sha256("setOverride:" + actorId + ":" + userId + ":"
                + request.eventType() + ":" + request.enabled());
        executeIdempotent(idempotencyKey, hash,
                () -> policyService.setUserOverride(userId, request.eventType(), request.enabled(), actorId));
    }

    @DeleteMapping("/users/{userId}/notification-overrides/{eventType}")
    public void clearOverride(
            @AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID userId,
            @PathVariable NotificationEventType eventType,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        requireIdempotencyKey(idempotencyKey);
        UUID actorId = actor != null ? actor.userId() : null;
        String hash = sha256("clearOverride:" + actorId + ":" + userId + ":" + eventType);
        executeIdempotent(idempotencyKey, hash,
                () -> policyService.clearUserOverride(userId, eventType, actorId));
    }

    private void executeIdempotent(String idempotencyKey, String requestHash, Runnable action) {
        if (idempotencyService == null) {
            action.run();
            return;
        }
        Runnable guarded = () -> {
            Optional<String> replay = idempotencyService.begin(idempotencyKey, requestHash);
            if (replay.isPresent()) {
                return;
            }
            action.run();
            idempotencyService.complete(idempotencyKey, "{}");
        };
        if (txTemplate != null) {
            txTemplate.executeWithoutResult(status -> guarded.run());
        } else {
            guarded.run();
        }
    }

    private static void requireIdempotencyKey(String key) {
        if (key == null || key.isBlank()) {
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
