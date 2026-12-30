package com.velan.production.notification.internal.api;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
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

    /**
     * Signals {@code unread-changed} for the given users after the current transaction commits,
     * or immediately if no transaction synchronization is active. No-op when SSE is disabled.
     */
    public static void signalUnreadChangedAfterCommit(NotificationSseService sseService, Collection<UUID> userIds) {
        if (sseService == null || userIds == null || userIds.isEmpty()) {
            return;
        }
        List<UUID> snapshot = List.copyOf(userIds);
        Runnable task = () -> {
            for (UUID userId : snapshot) {
                if (userId != null) {
                    sseService.signalUnreadChanged(userId);
                }
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }

    private record TicketEntry(UUID userId, Instant expiresAt) {
    }
}
