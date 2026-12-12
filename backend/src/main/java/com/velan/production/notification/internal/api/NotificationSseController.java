package com.velan.production.notification.internal.api;

import com.velan.production.shared.security.AuthenticatedUser;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/notifications")
@ConditionalOnProperty(prefix = "app.notifications", name = "sse-enabled", havingValue = "true")
public class NotificationSseController {

    private final NotificationSseService sseService;

    public NotificationSseController(NotificationSseService sseService) {
        this.sseService = sseService;
    }

    @PostMapping("/stream-ticket")
    public Map<String, String> issueTicket(@AuthenticationPrincipal AuthenticatedUser user) {
        return Map.of("ticket", sseService.issueTicket(user.userId()));
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestParam String ticket) {
        UUID userId = sseService.consumeTicket(ticket);
        if (userId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired stream ticket");
        }
        return sseService.connect(userId);
    }
}
