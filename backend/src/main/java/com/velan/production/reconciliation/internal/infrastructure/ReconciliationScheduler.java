package com.velan.production.reconciliation.internal.infrastructure;

import com.velan.production.reconciliation.internal.application.ReconciliationRunService;
import com.velan.production.reconciliation.internal.domain.ReconciliationTriggerType;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class ReconciliationScheduler {

    private final ReconciliationRunService runService;
    private final JdbcReconciliationRepository repository;

    public ReconciliationScheduler(ReconciliationRunService runService, JdbcReconciliationRepository repository) {
        this.runService = runService;
        this.repository = repository;
    }

    @Scheduled(cron = "0 0 8 * * *", zone = "Asia/Kolkata")
    @SchedulerLock(name = "reconciliationDailyRun", lockAtMostFor = "PT15M", lockAtLeastFor = "PT1M")
    public void runDaily() {
        runService.executeRun(ReconciliationTriggerType.SCHEDULED, null, null);
        repository.deleteRunsOlderThan(Instant.now().minus(30, ChronoUnit.DAYS));
    }
}
