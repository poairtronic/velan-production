package com.velan.production.order.internal.application;

import com.velan.production.integration.api.MaterialIssueNotice;
import com.velan.production.integration.api.RmMaterialInboxPort;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Consumes pending {@code MATERIAL_ISSUE} inbox events in per-Size-Card transactions
 * bounded by {@link MaterialSyncProperties#maxSizeCardsPerTick()} and {@link MaterialSyncProperties#tickTimeBudget()}
 * (Q22-15).
 */
@Component
public class MaterialSyncWorker {

    private static final int MAX_RETRIES = 3;
    private static final int MAX_EVENTS_PER_SC_ESTIMATE = 20;

    public record TickReport(
            int sizeCardsProcessed,
            int eventsProcessed,
            long tickDurationMs,
            List<Long> perSizeCardDurationMs,
            boolean budgetExhausted) {
    }

    private final RmMaterialInboxPort inboxPort;
    private final MaterialGateRepository repository;
    private final MaterialStatusService statusService;
    private final MaterialSyncProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public MaterialSyncWorker(
            RmMaterialInboxPort inboxPort,
            MaterialGateRepository repository,
            MaterialStatusService statusService,
            MaterialSyncProperties properties,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ObjectProvider<Clock> clockProvider) {
        this.inboxPort = Objects.requireNonNull(inboxPort, "inboxPort must not be null");
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.statusService = Objects.requireNonNull(statusService, "statusService must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.objectMapper = objectMapperProvider != null
                ? objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().build())
                : JsonMapper.builder().build();
        this.clock = clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC();
    }

    public int runOnce() {
        return runTick().eventsProcessed();
    }

    public TickReport runTick() {
        Instant tickStart = clock.instant();
        int fetchLimit = Math.max(properties.maxSizeCardsPerTick(), properties.maxSizeCardsPerTick() * MAX_EVENTS_PER_SC_ESTIMATE);
        List<RmMaterialInboxPort.PendingMaterialIssueEvent> events =
                inboxPort.loadPendingMaterialIssueEvents(fetchLimit);
        if (events.isEmpty()) {
            return new TickReport(0, 0, 0L, List.of(), false);
        }

        List<MaterialIssueNotice> parsed = new ArrayList<>(events.size());
        List<RmMaterialInboxPort.PendingMaterialIssueEvent> validEvents = new ArrayList<>(events.size());
        List<String> rmRefs = new ArrayList<>();
        List<String> scNumbers = new ArrayList<>();

        for (RmMaterialInboxPort.PendingMaterialIssueEvent ev : events) {
            try {
                MaterialIssueNotice notice = objectMapper.readValue(ev.normalizedPayloadJson(), MaterialIssueNotice.class);
                parsed.add(notice);
                validEvents.add(ev);
                if (notice.rmScId() != null && !notice.rmScId().isBlank()) {
                    rmRefs.add(notice.rmScId().trim());
                }
                scNumbers.add(notice.scNumber().trim().toLowerCase());
            } catch (Exception ex) {
                inboxPort.markFailedOrRetry(
                        ev.id(), ev.retryCount(), "Invalid MATERIAL_ISSUE JSON: " + ex.getMessage(), MAX_RETRIES, tickStart);
            }
        }

        if (validEvents.isEmpty()) {
            long elapsed = Math.max(0L, Duration.between(tickStart, clock.instant()).toMillis());
            return new TickReport(0, 0, elapsed, List.of(), false);
        }

        Map<String, UUID> byRmRef = repository.findSizeCardIdsByRmRefs(rmRefs);
        Map<String, UUID> byNumber = repository.findSizeCardIdsByNumbers(scNumbers);

        Map<UUID, List<MaterialIssueNotice>> noticesBySc = new LinkedHashMap<>();
        Map<UUID, List<RmMaterialInboxPort.PendingMaterialIssueEvent>> eventsBySc = new LinkedHashMap<>();

        for (int i = 0; i < validEvents.size(); i++) {
            RmMaterialInboxPort.PendingMaterialIssueEvent ev = validEvents.get(i);
            MaterialIssueNotice notice = parsed.get(i);
            UUID scId = null;
            if (notice.rmScId() != null && !notice.rmScId().isBlank()) {
                scId = byRmRef.get(notice.rmScId().trim());
            }
            if (scId == null) {
                scId = byNumber.get(notice.scNumber().trim().toLowerCase());
            }
            if (scId == null) {
                inboxPort.markIgnored(ev.id(), "No matching Size Card in Production for " + notice.scNumber(), tickStart);
                continue;
            }
            noticesBySc.computeIfAbsent(scId, k -> new ArrayList<>()).add(notice);
            eventsBySc.computeIfAbsent(scId, k -> new ArrayList<>()).add(ev);
        }

        int scProcessed = 0;
        int eventsProcessed = 0;
        boolean budgetExhausted = false;
        List<Long> perScMs = new ArrayList<>(Math.min(noticesBySc.size(), properties.maxSizeCardsPerTick()));
        List<UUID> consumedIds = new ArrayList<>(validEvents.size());

        for (Map.Entry<UUID, List<MaterialIssueNotice>> entry : noticesBySc.entrySet()) {
            if (scProcessed >= properties.maxSizeCardsPerTick()) {
                budgetExhausted = true;
                break;
            }
            if (scProcessed > 0
                    && Duration.between(tickStart, clock.instant()).compareTo(properties.tickTimeBudget()) >= 0) {
                budgetExhausted = true;
                break;
            }

            UUID scId = entry.getKey();
            List<RmMaterialInboxPort.PendingMaterialIssueEvent> scEvents = eventsBySc.get(scId);
            Instant scStart = clock.instant();
            try {
                statusService.applyRmSnapshot(scId, entry.getValue());
                for (RmMaterialInboxPort.PendingMaterialIssueEvent ev : scEvents) {
                    consumedIds.add(ev.id());
                    eventsProcessed++;
                }
                scProcessed++;
                perScMs.add(Math.max(0L, Duration.between(scStart, clock.instant()).toMillis()));
            } catch (Exception ex) {
                for (RmMaterialInboxPort.PendingMaterialIssueEvent ev : scEvents) {
                    inboxPort.markFailedOrRetry(ev.id(), ev.retryCount(), ex.getMessage(), MAX_RETRIES, clock.instant());
                }
            }
        }
        inboxPort.markConsumedBatch(consumedIds, clock.instant());
        long totalMs = Math.max(0L, Duration.between(tickStart, clock.instant()).toMillis());
        return new TickReport(scProcessed, eventsProcessed, totalMs, List.copyOf(perScMs), budgetExhausted);
    }
}
