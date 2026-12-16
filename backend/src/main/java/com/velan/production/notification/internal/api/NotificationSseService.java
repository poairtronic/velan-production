package com.velan.production.notification.internal.api;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

@Service
@ConditionalOnProperty(prefix = "app.notifications", name = "sse-enabled", havingValue = "true")
public class NotificationSseService {

    private static final long TICKET_TTL_SECONDS = 30L;
    private static final int MAX_EMITTERS_PER_USER = 3;
    private static final long EMITTER_TIMEOUT_MS = 30L * 60L * 1000L;

    private final Map<String, TicketEntry> tickets = new ConcurrentHashMap<>();
    private final Map<UUID, CopyOnWriteArrayList<SseEmitter>> emitters = new ConcurrentHashMap<>();
    private final Clock clock;

    public NotificationSseService(Clock clock) {
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    public String issueTicket(UUID userId) {
        String ticket = UUID.randomUUID().toString();
        tickets.put(ticket, new TicketEntry(userId, clock.instant().plusSeconds(TICKET_TTL_SECONDS)));
        return ticket;
    }

    public UUID consumeTicket(String ticket) {
        if (ticket == null || ticket.isBlank()) {
            return null;
        }
        TicketEntry entry = tickets.remove(ticket);
        if (entry == null || clock.instant().isAfter(entry.expiresAt())) {
            return null;
        }
        return entry.userId();
    }

    public SseEmitter connect(UUID userId) {
        CopyOnWriteArrayList<SseEmitter> list = emitters.computeIfAbsent(userId, k -> new CopyOnWriteArrayList<>());
        while (list.size() >= MAX_EMITTERS_PER_USER) {
            SseEmitter oldest = list.remove(0);
            oldest.complete();
        }
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        list.add(emitter);
        emitter.onCompletion(() -> list.remove(emitter));
        emitter.onTimeout(() -> list.remove(emitter));
        emitter.onError(e -> list.remove(emitter));
        try {
            emitter.send(SseEmitter.event().name("connected").data("ok"));
        } catch (IOException ex) {
            list.remove(emitter);
            emitter.completeWithError(ex);
        }
        return emitter;
    }

    public void signalUnreadChanged(UUID userId) {
        List<SseEmitter> list = emitters.get(userId);
        if (list == null) {
            return;
        }
        for (SseEmitter emitter : list) {
            try {
                emitter.send(SseEmitter.event().name("unread-changed").data("refresh"));
            } catch (IOException ex) {
                list.remove(emitter);
            }
        }
    }

    private record TicketEntry(UUID userId, Instant expiresAt) {
    }
}
