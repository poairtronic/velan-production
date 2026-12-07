package com.velan.production.order.internal.application;

import com.velan.production.integration.api.MaterialIssueNotice;
import com.velan.production.integration.api.RmMaterialInboxPort;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Consumes pending {@code MATERIAL_ISSUE} inbox events in batches bounded by {@link MaterialSyncProperties}.
 */
@Component
public class MaterialSyncWorker {

    private static final int MAX_RETRIES = 3;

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
        List<RmMaterialInboxPort.PendingMaterialIssueEvent> events =
                inboxPort.loadPendingMaterialIssueEvents(properties.maxSizeCardsPerTick());
        if (events.isEmpty()) {
            return 0;
        }

        Instant now = Instant.now(clock);
        Map<UUID, List<MaterialIssueNotice>> noticesBySc = new LinkedHashMap<>();
        Map<UUID, List<RmMaterialInboxPort.PendingMaterialIssueEvent>> eventsBySc = new LinkedHashMap<>();

        for (RmMaterialInboxPort.PendingMaterialIssueEvent ev : events) {
            MaterialIssueNotice notice;
            try {
                notice = objectMapper.readValue(ev.normalizedPayloadJson(), MaterialIssueNotice.class);
            } catch (Exception ex) {
                inboxPort.markFailedOrRetry(
                        ev.id(), ev.retryCount(), "Invalid MATERIAL_ISSUE JSON: " + ex.getMessage(), MAX_RETRIES, now);
                continue;
            }

            Optional<UUID> scId = repository.findSizeCardIdByRmRefOrNumber(notice.rmScId(), notice.scNumber());
            if (scId.isEmpty()) {
                inboxPort.markIgnored(ev.id(), "No matching Size Card in Production for " + notice.scNumber(), now);
                continue;
            }
            noticesBySc.computeIfAbsent(scId.get(), k -> new ArrayList<>()).add(notice);
            eventsBySc.computeIfAbsent(scId.get(), k -> new ArrayList<>()).add(ev);
        }

        int processed = 0;
        for (Map.Entry<UUID, List<MaterialIssueNotice>> entry : noticesBySc.entrySet()) {
            UUID scId = entry.getKey();
            List<RmMaterialInboxPort.PendingMaterialIssueEvent> scEvents = eventsBySc.get(scId);
            try {
                statusService.applyRmSnapshot(scId, entry.getValue());
                for (RmMaterialInboxPort.PendingMaterialIssueEvent ev : scEvents) {
                    inboxPort.markConsumed(ev.id(), now);
                    processed++;
                }
            } catch (Exception ex) {
                for (RmMaterialInboxPort.PendingMaterialIssueEvent ev : scEvents) {
                    inboxPort.markFailedOrRetry(ev.id(), ev.retryCount(), ex.getMessage(), MAX_RETRIES, now);
                }
            }
        }
        return processed;
    }
}
