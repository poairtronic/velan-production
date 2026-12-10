package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.EcrOutboxEnqueuePort;
import com.velan.production.integration.api.EcrOutboxEnqueuePort.EnqueueResult;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * ShedLock-guarded backfill sweep that enqueues executed QC exceptions whose
 * {@code ecr_outbox_event_id IS NULL} and whose SC has a non-blank {@code po_number}.
 * Missing-PO rows are excluded so they cannot starve the batch.
 */
@Component
@ConditionalOnProperty(prefix = "app.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class EcrExceptionEnqueueSweepJob {

    private final ObjectProvider<JdbcTemplate> jdbcProvider;
    private final EcrOutboxEnqueuePort enqueuePort;
    private final IntegrationProperties properties;
    private final ReentrantLock localLock = new ReentrantLock();

    public EcrExceptionEnqueueSweepJob(
            ObjectProvider<JdbcTemplate> jdbcProvider,
            EcrOutboxEnqueuePort enqueuePort,
            IntegrationProperties properties) {
        this.jdbcProvider = Objects.requireNonNull(jdbcProvider, "jdbcProvider must not be null");
        this.enqueuePort = Objects.requireNonNull(enqueuePort, "enqueuePort must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
    }

    @Scheduled(fixedDelayString = "${app.integration.ecr.enqueue-sweep-interval:PT5M}")
    @SchedulerLock(name = "ecrExceptionEnqueueSweep", lockAtMostFor = "PT5M", lockAtLeastFor = "PT1S")
    public void sweep() {
        if (!localLock.tryLock()) {
            return;
        }
        try {
            runOnce();
        } finally {
            localLock.unlock();
        }
    }

    public int runOnce() {
        if (!properties.ecr().enqueueSweepEnabled()) {
            return 0;
        }
        JdbcTemplate jdbc = jdbcProvider.getIfAvailable();
        if (jdbc == null) {
            throw new IllegalStateException("JdbcTemplate is not available");
        }
        int batchSize = properties.ecr().enqueueSweepBatchSize();
        List<UUID> candidateIds = jdbc.queryForList("""
                SELECT qe.id
                FROM qc_exceptions qe
                JOIN sc_headers sh ON sh.id = qe.sc_id
                LEFT JOIN purchase_orders pord ON pord.id = sh.po_id
                LEFT JOIN LATERAL (
                    SELECT pd.disposition
                    FROM pm_dispositions pd
                    WHERE pd.qc_exception_id = qe.id
                    ORDER BY pd.decided_at DESC, pd.id DESC
                    LIMIT 1
                ) latest_disp ON TRUE
                WHERE qe.executed_at IS NOT NULL
                  AND qe.status IN ('EXECUTED', 'RESOLVED')
                  AND qe.ecr_outbox_event_id IS NULL
                  AND COALESCE(latest_disp.disposition, '') <> 'CONTINUE'
                  AND sh.status <> 'CANCELLED'
                  AND pord.po_number IS NOT NULL
                  AND btrim(pord.po_number) <> ''
                ORDER BY qe.executed_at ASC, qe.id ASC
                LIMIT ?
                """, UUID.class, batchSize);
        if (candidateIds.isEmpty()) {
            return 0;
        }
        EnqueueResult result = enqueuePort.enqueue(candidateIds);
        return result.enqueued();
    }
}
