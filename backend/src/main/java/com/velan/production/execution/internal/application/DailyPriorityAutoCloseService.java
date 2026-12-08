package com.velan.production.execution.internal.application;

import com.velan.production.execution.api.DailyPriorityAutoClosePort;
import com.velan.production.execution.internal.domain.DailyPriorityEntry;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DailyPriorityAutoCloseService implements DailyPriorityAutoClosePort {

    public static final String REASON_SC_CANCELLED = "SC_CANCELLED";
    public static final String REASON_MATERIAL_REVOKED = "MATERIAL_REVOKED";

    private final DailyPriorityRepository repository;
    private final AuditService auditService;
    private final Clock clock;

    @Autowired
    public DailyPriorityAutoCloseService(
            DailyPriorityRepository repository,
            AuditService auditService,
            ObjectProvider<Clock> clockProvider) {
        this(
                repository,
                auditService,
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC());
    }

    public DailyPriorityAutoCloseService(
            DailyPriorityRepository repository,
            AuditService auditService,
            Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int closeForSizeCardCancel(UUID scId, UUID actingUserId, String correlationId) {
        Objects.requireNonNull(scId, "scId must not be null");
        Instant now = Instant.now(clock);
        List<DailyPriorityEntry> closed = repository.autoCloseActiveBySizeCard(
                scId, REASON_SC_CANCELLED, AuditService.SYSTEM_ACTOR_ID, now);
        recordAudits(closed, REASON_SC_CANCELLED, actingUserId, correlationId);
        return closed.size();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int closeForMaterialRevoke(List<UUID> scProductIds, UUID actingUserId, String correlationId) {
        if (scProductIds == null || scProductIds.isEmpty()) {
            return 0;
        }
        Instant now = Instant.now(clock);
        List<DailyPriorityEntry> closed = repository.autoCloseActiveByProductIds(
                scProductIds, REASON_MATERIAL_REVOKED, AuditService.SYSTEM_ACTOR_ID, now);
        recordAudits(closed, REASON_MATERIAL_REVOKED, actingUserId, correlationId);
        return closed.size();
    }

    private void recordAudits(
            List<DailyPriorityEntry> closedEntries,
            String reasonCode,
            UUID actingUserId,
            String correlationId) {
        if (closedEntries.isEmpty()) {
            return;
        }
        for (DailyPriorityEntry entry : closedEntries) {
            Map<String, Object> newVal = new LinkedHashMap<>();
            newVal.put("status", "AUTO_CLOSED");
            newVal.put("closedReason", reasonCode);
            newVal.put("operatorId", entry.operatorId().toString());
            newVal.put("priorityDate", entry.priorityDate().toString());
            newVal.put("scProductId", entry.scProductId().toString());
            newVal.put("snapshotStepId", entry.snapshotStepId().toString());
            if (actingUserId != null) {
                newVal.put("actingUserId", actingUserId.toString());
            }
            if (correlationId != null && !correlationId.isBlank()) {
                newVal.put("correlationId", correlationId);
            }

            auditService.record(
                    AuditEvent.of(
                            AuditAction.STATUS_CHANGE,
                            "DAILY_PRIORITY_ENTRY",
                            entry.id().toString(),
                            entry.scId(),
                            Map.of("status", "ACTIVE", "priorityRank", entry.priorityRank()),
                            newVal,
                            reasonCode),
                    AuditService.SYSTEM_ACTOR_ID,
                    "SYSTEM");
        }
    }
}
